package com.smartdelivery.dispatch.messaging.repository;

import com.smartdelivery.dispatch.messaging.model.MessagingModels.Event;
import com.smartdelivery.dispatch.messaging.model.MessagingModels.Notification;
import com.smartdelivery.dispatch.messaging.model.MessagingModels.PendingEvent;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
@Profile("demo & messaging")
public class MessagingRepository {
    private final JdbcClient db;

    MessagingRepository(JdbcClient db) {
        this.db = db;
    }

    public Optional<PendingEvent> claim() {
        return db.sql("""
                SELECT event_id, aggregate_id, payload::text AS body, attempts
                FROM outbox AS candidate
                WHERE published_at IS NULL
                  AND COALESCE(next_retry_at, created_at) <= clock_timestamp()
                  AND NOT EXISTS (
                    SELECT 1 FROM outbox AS earlier
                    WHERE earlier.aggregate_id = candidate.aggregate_id AND earlier.published_at IS NULL
                      AND (earlier.aggregate_version, earlier.created_at, earlier.event_id)
                        < (candidate.aggregate_version, candidate.created_at, candidate.event_id)
                  )
                ORDER BY COALESCE(next_retry_at, created_at), event_id
                LIMIT 1 FOR UPDATE OF candidate SKIP LOCKED
                """).query(PendingEvent.class).optional();
    }

    public void published(UUID eventId) {
        db.sql("UPDATE outbox SET published_at = clock_timestamp(), next_retry_at = NULL WHERE event_id = ?")
                .param(eventId).update();
    }

    public void retry(UUID eventId, long delayMillis) {
        db.sql("""
                UPDATE outbox SET attempts = LEAST(attempts::bigint + 1, 2147483647),
                    next_retry_at = clock_timestamp() + ? * INTERVAL '1 millisecond'
                WHERE event_id = ?
                """).params(delayMillis, eventId).update();
    }

    public void notifyOnce(String consumer, Event event) {
        int inserted = db.sql("""
                INSERT INTO processed_events (consumer_name, event_id) VALUES (?, ?)
                ON CONFLICT DO NOTHING
                """).params(consumer, event.eventId()).update();
        if (inserted == 0) {
            return;
        }
        // Allocate positions in commit order across Kafka partitions and app instances.
        db.sql("SELECT 1 FROM pg_advisory_xact_lock(40304001)").query(Integer.class).single();
        db.sql("""
                INSERT INTO dispatch_notifications (event_id, delivery_id, aggregate_version, type)
                VALUES (?, ?, ?, ?)
                """).params(event.eventId(), event.aggregateId(), event.aggregateVersion(), event.type()).update();
    }

    public long position() {
        return db.sql("SELECT COALESCE(MAX(position), 0) FROM dispatch_notifications").query(Long.class).single();
    }

    public List<Notification> after(long position) {
        return db.sql("""
                SELECT position, event_id, delivery_id, aggregate_version, type FROM dispatch_notifications
                WHERE position > ? ORDER BY position LIMIT 100
                """).param(position).query(Notification.class).list();
    }

    public long pendingCount() {
        return db.sql("SELECT count(*) FROM outbox WHERE published_at IS NULL").query(Long.class).single();
    }

    public double oldestSeconds() {
        return db.sql("""
                SELECT COALESCE(EXTRACT(EPOCH FROM clock_timestamp() - min(created_at)), 0)
                FROM outbox WHERE published_at IS NULL
                """).query(Double.class).single();
    }
}
