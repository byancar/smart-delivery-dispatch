package com.smartdelivery.dispatch.local;

import com.smartdelivery.dispatch.local.LocalDispatchService.Delivery;
import com.smartdelivery.dispatch.local.LocalDispatchService.Offer;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

@Component
@EnableScheduling
@Profile("demo")
class InitialDispatchWorker {
    private final JdbcClient db;
    private final LocalDispatchService dispatch;
    private final TransactionTemplate transactions;
    private final int offerSeconds;

    InitialDispatchWorker(JdbcClient db, LocalDispatchService dispatch, TransactionTemplate transactions,
            @Value("${dispatch.demo.offer-seconds}") int offerSeconds) {
        if (offerSeconds < 1 || offerSeconds > 300) {
            throw new IllegalArgumentException("Demo offer duration must be between 1 and 300 seconds");
        }
        this.db = db;
        this.dispatch = dispatch;
        this.transactions = transactions;
        this.offerSeconds = offerSeconds;
    }

    @Scheduled(fixedDelayString = "${dispatch.demo.poll-ms}")
    void dispatchDueDelivery() {
        transactions.executeWithoutResult(transaction -> db.sql("""
                SELECT id, order_id, driver_id, status, required_vehicle, round, version
                FROM deliveries WHERE status = 'SEARCHING' AND next_attempt_at <= clock_timestamp()
                ORDER BY next_attempt_at, id LIMIT 1 FOR UPDATE SKIP LOCKED
                """).query(Delivery.class).optional().ifPresent(this::dispatchLocked));
    }

    private void dispatchLocked(Delivery delivery) {
        Delivery current = delivery;
        var expired = db.sql("""
                UPDATE offers SET status = 'EXPIRED' WHERE delivery_id = ? AND status = 'PENDING'
                    AND expires_at <= clock_timestamp()
                RETURNING id, delivery_id, driver_id, round, status, expires_at
                """).param(current.id()).query(Offer.class).list();
        for (Offer offer : expired) {
            current = advance(current.id(), current.round(), null);
            dispatch.event(current, "OfferExpired", offer);
        }

        var pending = db.sql("""
                SELECT min(expires_at) FROM offers WHERE delivery_id = ? AND status = 'PENDING'
                """).param(current.id()).query(OffsetDateTime.class).optional();
        if (pending.isPresent()) {
            db.sql("UPDATE deliveries SET next_attempt_at = ? WHERE id = ?")
                    .params(pending.get(), current.id()).update();
            return;
        }

        var candidates = db.sql("""
                SELECT d.id FROM drivers d WHERE d.online AND (? = 'ANY' OR d.vehicle = ?)
                    AND NOT EXISTS (SELECT 1 FROM deliveries WHERE driver_id = d.id
                        AND status IN ('ASSIGNED', 'PICKED_UP'))
                    AND NOT EXISTS (SELECT 1 FROM offers WHERE delivery_id = ? AND driver_id = d.id
                        AND status IN ('REJECTED', 'EXPIRED', 'ACCEPTED') AND round <= ?)
                ORDER BY d.id
                """).params(current.requiredVehicle(), current.requiredVehicle(), current.id(), current.round())
                .query(UUID.class).list();
        if (candidates.isEmpty()) {
            db.sql("UPDATE deliveries SET next_attempt_at = clock_timestamp() + interval '5 seconds' WHERE id = ?")
                    .param(current.id()).update();
            return;
        }

        int nextRound = db.sql("SELECT coalesce(max(round), 0) + 1 FROM offers WHERE delivery_id = ?")
                .param(current.id()).query(Integer.class).single();
        int round = Math.max(current.round(), nextRound);
        Offer offer = db.sql("""
                INSERT INTO offers (id, delivery_id, driver_id, round, status, expires_at, score, score_details)
                VALUES (?, ?, ?, ?, 'PENDING', clock_timestamp() + make_interval(secs => ?), 0,
                    '{"strategy":"INITIAL_UUID_ORDER"}'::jsonb)
                RETURNING id, delivery_id, driver_id, round, status, expires_at
                """).params(UUID.randomUUID(), current.id(), candidates.getFirst(), round, offerSeconds)
                .query(Offer.class).single();
        Delivery updated = advance(current.id(), round, offer.expiresAt());
        dispatch.event(updated, "OfferCreated", offer);
    }

    private Delivery advance(UUID id, int round, OffsetDateTime nextAttempt) {
        return db.sql("""
                UPDATE deliveries SET round = ?, version = version + 1, next_attempt_at = ?, updated_at = clock_timestamp()
                WHERE id = ? RETURNING id, order_id, driver_id, status, required_vehicle, round, version
                """).params(round, nextAttempt, id).query(Delivery.class).single();
    }
}
