package com.smartdelivery.dispatch.local.repository;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartdelivery.dispatch.local.model.DispatchModels.CandidateEvaluation;
import com.smartdelivery.dispatch.local.model.DispatchModels.CreateDelivery;
import com.smartdelivery.dispatch.local.model.DispatchModels.DecisionAttempt;
import com.smartdelivery.dispatch.local.model.DispatchModels.DecisionReport;
import com.smartdelivery.dispatch.local.model.DispatchModels.Delivery;
import com.smartdelivery.dispatch.local.model.DispatchModels.Driver;
import com.smartdelivery.dispatch.local.model.DispatchModels.History;
import com.smartdelivery.dispatch.local.model.DispatchModels.Offer;
import com.smartdelivery.dispatch.local.model.DispatchModels.SearchOutcome;
import com.smartdelivery.dispatch.local.model.DispatchScoring;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
@Profile("demo")
public class DispatchRepository {
    private static final String DELIVERY_FIELDS =
            "id, order_id, driver_id, status, required_vehicle, round, version, "
            + "pickup_lat, pickup_lon, dropoff_lat, dropoff_lon, ready_at, "
            + "search_deadline_at, search_radius_m, search_failure_reason";
    private static final String DRIVER_FIELDS = "id, vehicle, online, session_id, version, idle_since";
    private static final String OFFER_FIELDS = "id, delivery_id, driver_id, round, status, expires_at";

    private final JdbcClient db;
    private final ObjectMapper json;

    public DispatchRepository(JdbcClient db, ObjectMapper json) {
        this.db = db;
        this.json = json;
    }

    public record SavedCommand(String requestHash, int httpStatus, String responseBody) {}

    public record NewCandidate(
            UUID driverId,
            boolean eligible,
            boolean selected,
            String reason,
            Integer ranking,
            Double distanceMeters,
            Double etaPickupSeconds,
            Double etaDropoffSeconds,
            Double prepRemainingSeconds,
            Double idleSeconds,
            Double score,
            String scoreDetails) {}

    private record AttemptRow(
            UUID id,
            int round,
            int radiusMeters,
            String outcome,
            String detail,
            OffsetDateTime searchedAt) {}

    private record CandidateRow(UUID attemptId, CandidateEvaluation evaluation) {}

    public List<Delivery> dashboardDeliveries() {
        return db.sql("SELECT " + DELIVERY_FIELDS + " " + """
                 FROM (
                    SELECT * FROM deliveries WHERE status IN ('SEARCHING', 'ASSIGNED', 'PICKED_UP')
                    UNION ALL
                    (SELECT * FROM deliveries WHERE status IN ('DELIVERED', 'FAILED', 'CANCELLED')
                     ORDER BY updated_at DESC, id LIMIT 50)
                 ) AS visible ORDER BY updated_at DESC, id
                """).query(Delivery.class).list();
    }

    public List<Offer> dashboardOffers() {
        return db.sql("""
                SELECT o.id, o.delivery_id, o.driver_id, o.round, o.status, o.expires_at
                FROM offers o JOIN deliveries d ON o.delivery_id = d.id AND o.round = d.round
                WHERE d.status = 'SEARCHING' AND o.status = 'PENDING' AND o.expires_at > CURRENT_TIMESTAMP
                ORDER BY o.expires_at, o.id
                """).query(Offer.class).list();
    }

    public boolean reserveCommand(UUID actorId, String operation, String key, String hash) {
        return db.sql("""
                INSERT INTO idempotency_keys (actor_id, operation, key, request_hash)
                VALUES (?, ?, ?, ?) ON CONFLICT DO NOTHING
                """).params(actorId, operation, key, hash).update() == 1;
    }

    public SavedCommand savedCommand(UUID actorId, String operation, String key) {
        return db.sql("""
                SELECT request_hash, http_status, response_body::text AS response_body
                FROM idempotency_keys WHERE actor_id = ? AND operation = ? AND key = ?
                """).params(actorId, operation, key).query(SavedCommand.class).single();
    }

    public String finishCommand(UUID actorId, String operation, String key, int status, String body) {
        return db.sql("""
                UPDATE idempotency_keys SET http_status = ?, response_body = CAST(? AS jsonb)
                WHERE actor_id = ? AND operation = ? AND key = ? RETURNING response_body::text
                """).params(status, body, actorId, operation, key).query(String.class).single();
    }

    public Optional<UUID> driverIdForCredential(String hash) {
        return db.sql("SELECT id FROM drivers WHERE credential_hash = ?")
                .param(hash).query(UUID.class).optional();
    }

    public Optional<Driver> registerDriver(String vehicle, String credentialHash) {
        return db.sql("""
                INSERT INTO drivers (id, vehicle, credential_hash, version)
                VALUES (?, ?, ?, 1) ON CONFLICT (credential_hash) DO NOTHING RETURNING
                """ + DRIVER_FIELDS).params(UUID.randomUUID(), vehicle, credentialHash)
                .query(Driver.class).optional();
    }

    public Optional<Driver> findDriver(UUID id) {
        return db.sql("SELECT " + DRIVER_FIELDS + " FROM drivers WHERE id = ?")
                .param(id).query(Driver.class).optional();
    }

    public Optional<Driver> lockDriver(UUID id) {
        return db.sql("SELECT " + DRIVER_FIELDS + " FROM drivers WHERE id = ? FOR UPDATE")
                .param(id).query(Driver.class).optional();
    }

    /**
     * Locks drivers in UUID order, independent of their score order, so two
     * dispatch rounds can never acquire the same pair of driver locks in
     * opposite orders. Drivers locked elsewhere are skipped instead of waited on.
     */
    public List<Driver> lockDrivers(Collection<UUID> ids) {
        if (ids.isEmpty()) {
            return List.of();
        }
        UUID[] ordered = ids.stream().distinct().sorted().toArray(UUID[]::new);
        String placeholders = Arrays.stream(ordered).map(ignored -> "?")
                .collect(Collectors.joining(", "));
        Object[] parameters = Arrays.copyOf(ordered, ordered.length, Object[].class);
        return db.sql("SELECT " + DRIVER_FIELDS + " FROM drivers WHERE id IN (" + placeholders
                + ") ORDER BY id FOR UPDATE SKIP LOCKED").params(parameters)
                .query(Driver.class).list();
    }

    public Driver setAvailability(UUID id, boolean online, UUID sessionId) {
        return db.sql("""
                UPDATE drivers SET online = ?, session_id = ?,
                    idle_since = CASE WHEN ? AND NOT EXISTS (
                        SELECT 1 FROM deliveries WHERE driver_id = drivers.id AND status IN ('ASSIGNED', 'PICKED_UP')
                    ) THEN clock_timestamp() END, version = version + 1
                WHERE id = ? RETURNING
                """ + DRIVER_FIELDS).params(online, sessionId, online, id).query(Driver.class).single();
    }

    public boolean driverHasActiveDelivery(UUID id) {
        return db.sql("""
                SELECT EXISTS (SELECT 1 FROM deliveries WHERE driver_id = ? AND status IN ('ASSIGNED', 'PICKED_UP'))
                """).param(id).query(Boolean.class).single();
    }

    public void setIdle(UUID driverId, boolean idle) {
        db.sql("""
                UPDATE drivers SET idle_since = CASE WHEN online AND ? THEN clock_timestamp() END,
                    version = version + 1 WHERE id = ?
                """).params(idle, driverId).update();
    }

    public Optional<Delivery> insertDelivery(CreateDelivery input, int searchWindowSeconds, int initialRadiusM) {
        return db.sql("""
                INSERT INTO deliveries (id, order_id, status, pickup_lat, pickup_lon, dropoff_lat, dropoff_lon,
                    ready_at, required_vehicle, version, next_attempt_at, search_deadline_at, search_radius_m)
                VALUES (?, ?, 'SEARCHING', ?, ?, ?, ?, ?, ?, 1, clock_timestamp(),
                    clock_timestamp() + CAST(? AS double precision) * INTERVAL '1 second', ?)
                ON CONFLICT (order_id) DO NOTHING RETURNING
                """ + DELIVERY_FIELDS).params(UUID.randomUUID(), input.orderId(), input.pickup().lat(),
                        input.pickup().lon(), input.dropoff().lat(), input.dropoff().lon(),
                        input.readyAt().withOffsetSameInstant(ZoneOffset.UTC),
                        input.requiredVehicle().name(), searchWindowSeconds, initialRadiusM)
                .query(Delivery.class).optional();
    }

    public Delivery deliveryForOrder(UUID id) {
        return db.sql("SELECT " + DELIVERY_FIELDS + " FROM deliveries WHERE order_id = ?")
                .param(id).query(Delivery.class).single();
    }

    public Optional<Delivery> readDelivery(UUID id, boolean forUpdate) {
        String lock = forUpdate ? " FOR UPDATE" : " FOR SHARE";
        return db.sql("SELECT " + DELIVERY_FIELDS + " FROM deliveries WHERE id = ?" + lock)
                .param(id).query(Delivery.class).optional();
    }

    public List<History> history(UUID id) {
        return db.sql("""
                SELECT actor_id, from_status, to_status, reason, occurred_at
                FROM delivery_history WHERE delivery_id = ? ORDER BY occurred_at, id
                """).param(id).query(History.class).list();
    }

    public void recordTransition(UUID id, UUID actor, String from, String to, String reason) {
        db.sql("""
                INSERT INTO delivery_history (id, delivery_id, actor_id, from_status, to_status, reason, occurred_at)
                VALUES (?, ?, ?, ?, ?, ?, clock_timestamp())
                """).params(UUID.randomUUID(), id, actor, from, to, reason).update();
    }

    public boolean hasHistoryReason(UUID id, String reason) {
        return db.sql("""
                SELECT EXISTS (SELECT 1 FROM delivery_history WHERE delivery_id = ? AND reason = ?)
                """).params(id, reason).query(Boolean.class).single();
    }

    public List<Offer> offersForDriver(UUID driverId) {
        return db.sql("""
                SELECT o.id, o.delivery_id, o.driver_id, o.round, o.status, o.expires_at
                FROM offers o JOIN deliveries d ON d.id = o.delivery_id
                WHERE o.driver_id = ? AND o.status = 'PENDING' AND o.expires_at > clock_timestamp()
                    AND d.status = 'SEARCHING' AND d.round = o.round
                ORDER BY o.expires_at, o.id
                """).param(driverId).query(Offer.class).list();
    }

    public Optional<UUID> deliveryForOwnedOffer(UUID id, UUID driverId) {
        return db.sql("SELECT delivery_id FROM offers WHERE id = ? AND driver_id = ?")
                .params(id, driverId).query(UUID.class).optional();
    }

    public Offer lockOffer(UUID id) {
        return db.sql("SELECT " + OFFER_FIELDS + " FROM offers WHERE id = ? FOR UPDATE")
                .param(id).query(Offer.class).single();
    }

    public Optional<Offer> decidePendingOffer(UUID id, String status) {
        return db.sql("""
                UPDATE offers SET status = ? WHERE id = ? AND status = 'PENDING'
                    AND expires_at > clock_timestamp() RETURNING
                """ + OFFER_FIELDS).params(status, id).query(Offer.class).optional();
    }

    public void cancelPendingOffers(UUID deliveryId) {
        db.sql("UPDATE offers SET status = 'CANCELLED' WHERE delivery_id = ? AND status = 'PENDING'")
                .param(deliveryId).update();
    }

    public Delivery transition(UUID id, String status, UUID driverId, int round, boolean due) {
        return db.sql("""
                UPDATE deliveries SET status = ?, driver_id = ?, round = ?, version = version + 1,
                    next_attempt_at = CASE WHEN ? THEN clock_timestamp() END, updated_at = clock_timestamp()
                WHERE id = ? RETURNING
                """ + DELIVERY_FIELDS).params(status, driverId, round, due, id).query(Delivery.class).single();
    }

    public Optional<Delivery> lockNextDueDelivery() {
        return db.sql("SELECT " + DELIVERY_FIELDS + " " + """
                 FROM deliveries WHERE status = 'SEARCHING' AND next_attempt_at <= statement_timestamp()
                 ORDER BY next_attempt_at, id LIMIT 1 FOR UPDATE SKIP LOCKED
                """).query(Delivery.class).optional();
    }

    public List<Offer> expireOffers(UUID deliveryId) {
        return db.sql("""
                UPDATE offers SET status = 'EXPIRED' WHERE delivery_id = ? AND status = 'PENDING'
                    AND expires_at <= clock_timestamp()
                RETURNING
                """ + OFFER_FIELDS).param(deliveryId).query(Offer.class).list();
    }

    public Optional<OffsetDateTime> earliestPendingDeadline(UUID deliveryId, int round) {
        return db.sql("""
                SELECT min(expires_at) FROM offers WHERE delivery_id = ? AND round = ? AND status = 'PENDING'
                """).params(deliveryId, round).query(OffsetDateTime.class).optional();
    }

    public Set<UUID> attemptedDriverIds(UUID deliveryId) {
        return Set.copyOf(db.sql("""
                SELECT DISTINCT driver_id FROM offers WHERE delivery_id = ?
                    AND status IN ('REJECTED', 'EXPIRED', 'ACCEPTED')
                """).param(deliveryId).query(UUID.class).list());
    }

    public int nextOfferRound(UUID deliveryId) {
        return db.sql("SELECT coalesce(max(round), 0) + 1 FROM offers WHERE delivery_id = ?")
                .param(deliveryId).query(Integer.class).single();
    }

    public Offer insertOffer(UUID deliveryId, UUID driverId, int round, OffsetDateTime expiresAt,
            double score, String scoreDetails) {
        return db.sql("""
                INSERT INTO offers (id, delivery_id, driver_id, round, status, expires_at, score, score_details)
                VALUES (?, ?, ?, ?, 'PENDING', ?, ?, CAST(? AS jsonb))
                RETURNING
                """ + OFFER_FIELDS).params(UUID.randomUUID(), deliveryId, driverId, round, expiresAt, score, scoreDetails)
                .query(Offer.class).single();
    }

    public Delivery advanceDispatchVersion(UUID id, int round) {
        return db.sql("""
                UPDATE deliveries SET round = ?, version = version + 1, updated_at = clock_timestamp()
                WHERE id = ? RETURNING
                """ + DELIVERY_FIELDS).params(round, id).query(Delivery.class).single();
    }

    public void schedule(UUID id, OffsetDateTime nextAttempt) {
        db.sql("UPDATE deliveries SET next_attempt_at = ? WHERE id = ?").params(nextAttempt, id).update();
    }

    public void setSearchRadius(UUID id, int radiusM) {
        db.sql("UPDATE deliveries SET search_radius_m = ?, updated_at = clock_timestamp() WHERE id = ?")
                .params(radiusM, id).update();
    }

    public Delivery failSearch(UUID id, String reason) {
        return db.sql("""
                UPDATE deliveries SET status = 'FAILED', next_attempt_at = NULL, search_failure_reason = ?,
                    version = version + 1, updated_at = clock_timestamp()
                WHERE id = ? RETURNING
                """ + DELIVERY_FIELDS).params(reason, id).query(Delivery.class).single();
    }

    public OffsetDateTime now() {
        return db.sql("SELECT clock_timestamp()").query(OffsetDateTime.class).single();
    }

    public void insertEvent(UUID eventId, UUID aggregateId, long version, String type, String body,
            OffsetDateTime occurredAt) {
        db.sql("""
                INSERT INTO outbox (event_id, aggregate_id, aggregate_version, type, payload, created_at)
                VALUES (?, ?, ?, ?, CAST(? AS jsonb), ?)
                """).params(eventId, aggregateId, version, type, body, occurredAt).update();
    }

    public UUID insertAttempt(UUID deliveryId, int round, int radiusM, SearchOutcome outcome, String detail,
            OffsetDateTime searchedAt) {
        UUID id = UUID.randomUUID();
        db.sql("""
                INSERT INTO dispatch_attempts (id, delivery_id, round, radius_m, outcome, detail, searched_at)
                VALUES (?, ?, ?, ?, ?, ?, ?)
                """).params(id, deliveryId, round, radiusM, outcome.name(), detail, searchedAt).update();
        return id;
    }

    public void insertCandidate(UUID attemptId, NewCandidate candidate) {
        db.sql("""
                INSERT INTO dispatch_candidates (id, attempt_id, driver_id, eligible, selected, reason, ranking,
                    distance_m, eta_pickup_s, eta_dropoff_s, prep_remaining_s, idle_s, score, score_details)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, CAST(? AS jsonb))
                """).params(UUID.randomUUID(), attemptId, candidate.driverId(), candidate.eligible(),
                        candidate.selected(), candidate.reason(), candidate.ranking(), candidate.distanceMeters(),
                        candidate.etaPickupSeconds(), candidate.etaDropoffSeconds(),
                        candidate.prepRemainingSeconds(), candidate.idleSeconds(), candidate.score(),
                        candidate.scoreDetails()).update();
    }

    public DecisionReport decisionReport(Delivery delivery) {
        List<AttemptRow> attempts = db.sql("""
                SELECT id, round, radius_m, outcome, detail, searched_at
                FROM dispatch_attempts WHERE delivery_id = ? ORDER BY searched_at, id
                """).param(delivery.id()).query((rs, row) -> new AttemptRow(
                        rs.getObject("id", UUID.class),
                        rs.getInt("round"),
                        rs.getInt("radius_m"),
                        rs.getString("outcome"),
                        rs.getString("detail"),
                        rs.getObject("searched_at", OffsetDateTime.class))).list();
        Map<UUID, List<CandidateEvaluation>> candidatesByAttempt = new HashMap<>();
        List<CandidateRow> candidates = db.sql("""
                SELECT c.attempt_id, c.driver_id, c.eligible, c.selected, c.reason, c.ranking,
                    c.distance_m, c.eta_pickup_s, c.eta_dropoff_s, c.prep_remaining_s, c.idle_s,
                    c.score, c.score_details::text AS score_details
                FROM dispatch_candidates c JOIN dispatch_attempts a ON a.id = c.attempt_id
                WHERE a.delivery_id = ?
                ORDER BY a.searched_at, a.id, c.selected DESC, c.ranking NULLS LAST, c.driver_id
                """).param(delivery.id()).query((rs, row) -> new CandidateRow(
                        rs.getObject("attempt_id", UUID.class),
                        new CandidateEvaluation(
                                rs.getObject("driver_id", UUID.class),
                                rs.getBoolean("eligible"),
                                rs.getBoolean("selected"),
                                rs.getString("reason"),
                                (Integer) rs.getObject("ranking"),
                                (Double) rs.getObject("distance_m"),
                                (Double) rs.getObject("eta_pickup_s"),
                                (Double) rs.getObject("eta_dropoff_s"),
                                (Double) rs.getObject("prep_remaining_s"),
                                (Double) rs.getObject("idle_s"),
                                (Double) rs.getObject("score"),
                                parseJson(rs.getString("score_details"))))).list();
        for (CandidateRow candidate : candidates) {
            candidatesByAttempt.computeIfAbsent(candidate.attemptId(), ignored -> new ArrayList<>())
                    .add(candidate.evaluation());
        }
        List<DecisionAttempt> reportAttempts = attempts.stream()
                .map(attempt -> new DecisionAttempt(attempt.id(), attempt.round(), attempt.radiusMeters(),
                        attempt.outcome(), attempt.detail(), attempt.searchedAt(),
                        List.copyOf(candidatesByAttempt.getOrDefault(attempt.id(), List.of()))))
                .toList();
        return new DecisionReport(delivery.id(), delivery.status(), delivery.round(), delivery.searchDeadlineAt(),
                delivery.searchRadiusM(), "SCORE_V1", DispatchScoring.WEIGHTS_VERSION, DispatchScoring.WEIGHTS,
                reportAttempts);
    }

    private JsonNode parseJson(String raw) {
        if (raw == null) {
            return null;
        }
        try {
            return json.readTree(raw);
        } catch (JsonProcessingException error) {
            throw new IllegalStateException("Invalid score details stored in dispatch_candidates", error);
        }
    }
}
