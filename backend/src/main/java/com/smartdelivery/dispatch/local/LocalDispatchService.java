package com.smartdelivery.dispatch.local;

import static com.smartdelivery.dispatch.local.DispatchFailure.conflict;
import static com.smartdelivery.dispatch.local.DispatchFailure.missing;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartdelivery.dispatch.local.LocalDispatchController.CreateDelivery;
import com.smartdelivery.dispatch.local.LocalDispatchController.DeliveryAction;
import com.smartdelivery.dispatch.local.LocalDispatchController.OfferAction;
import com.smartdelivery.dispatch.local.LocalDispatchController.Vehicle;
import com.smartdelivery.dispatch.local.LocalIdentity.Actor;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
@Profile("demo")
class LocalDispatchService {
    private static final String DELIVERY_FIELDS =
            "id, order_id, driver_id, status, required_vehicle, round, version";
    private static final String OFFER_FIELDS = "id, delivery_id, driver_id, round, status, expires_at";
    private final JdbcClient db;
    private final TransactionTemplate transactions;
    private final ObjectMapper json;

    LocalDispatchService(JdbcClient db, TransactionTemplate transactions, ObjectMapper json) {
        this.db = db;
        this.transactions = transactions;
        this.json = json;
    }

    record Driver(UUID id, String vehicle, boolean online, UUID sessionId, long version) {}
    record Delivery(UUID id, UUID orderId, UUID driverId, String status, String requiredVehicle,
                    int round, long version) {}
    record Offer(UUID id, UUID deliveryId, UUID driverId, int round, String status, OffsetDateTime expiresAt) {}
    record History(UUID actorId, String fromStatus, String toStatus, String reason, OffsetDateTime occurredAt) {}
    record Snapshot(Delivery delivery, List<History> history) {}
    record SavedCommand(String requestHash, int httpStatus, String responseBody) {}

    ResponseEntity<JsonNode> command(Actor actor, String operation, String key, Object input,
            HttpStatus status, Supplier<?> effect) {
        if (key.isBlank() || key.length() > 128) {
            throw new DispatchFailure(HttpStatus.BAD_REQUEST, "INVALID_KEY", "Use an idempotency key of 1–128 characters");
        }
        String hash = LocalIdentity.hash(encode(input));
        return Objects.requireNonNull(transactions.execute(transaction -> {
            int reserved = db.sql("""
                    INSERT INTO idempotency_keys (actor_id, operation, key, request_hash)
                    VALUES (?, ?, ?, ?) ON CONFLICT DO NOTHING
                    """).params(actor.id(), operation, key, hash).update();
            if (reserved == 0) {
                SavedCommand saved = db.sql("""
                        SELECT request_hash, http_status, response_body::text AS response_body
                        FROM idempotency_keys WHERE actor_id = ? AND operation = ? AND key = ?
                        """).params(actor.id(), operation, key).query(SavedCommand.class).single();
                if (!saved.requestHash().equals(hash)) {
                    throw conflict("KEY_REUSED", "Idempotency key already binds a different request");
                }
                return ResponseEntity.status(saved.httpStatus()).body(decode(saved.responseBody()));
            }

            String body = db.sql("""
                    UPDATE idempotency_keys SET http_status = ?, response_body = CAST(? AS jsonb)
                    WHERE actor_id = ? AND operation = ? AND key = ? RETURNING response_body::text
                    """).params(status.value(), encode(effect.get()), actor.id(), operation, key)
                    .query(String.class).single();
            return ResponseEntity.status(status).body(decode(body));
        }));
    }

    Driver register(Vehicle vehicle, String credentialHash) {
        Driver registered = db.sql("""
                INSERT INTO drivers (id, vehicle, credential_hash, version)
                VALUES (?, ?, ?, 1) ON CONFLICT (credential_hash) DO NOTHING
                RETURNING id, vehicle, online, session_id, version
                """).params(UUID.randomUUID(), vehicle.name(), credentialHash).query(Driver.class).optional()
                .orElseThrow(() -> conflict("CREDENTIAL_IN_USE", "Credential is already in use"));
        event(registered.id(), registered.version(), "DriverRegistered", registered);
        return registered;
    }

    Driver availability(UUID id, boolean online) {
        Driver current = lockDriver(id);
        if (current.online() == online) {
            return current;
        }
        Driver updated = db.sql("""
                UPDATE drivers SET online = ?, session_id = ?,
                    idle_since = CASE WHEN ? AND NOT EXISTS (
                        SELECT 1 FROM deliveries WHERE driver_id = drivers.id AND status IN ('ASSIGNED', 'PICKED_UP')
                    ) THEN clock_timestamp() END, version = version + 1
                WHERE id = ? RETURNING id, vehicle, online, session_id, version
                """).params(online, online ? UUID.randomUUID() : null, online, id).query(Driver.class).single();
        event(updated.id(), updated.version(), "DriverAvailabilityChanged", updated);
        return updated;
    }

    Delivery create(CreateDelivery input, UUID actor) {
        var inserted = db.sql("""
                INSERT INTO deliveries (id, order_id, status, pickup_lat, pickup_lon, dropoff_lat, dropoff_lon,
                    ready_at, required_vehicle, version, next_attempt_at)
                VALUES (?, ?, 'SEARCHING', ?, ?, ?, ?, ?, ?, 1, clock_timestamp())
                ON CONFLICT (order_id) DO NOTHING RETURNING
                """ + DELIVERY_FIELDS).params(UUID.randomUUID(), input.orderId(), input.pickup().lat(),
                        input.pickup().lon(), input.dropoff().lat(), input.dropoff().lon(),
                        input.readyAt(), input.requiredVehicle().name()).query(Delivery.class).optional();
        if (inserted.isEmpty()) {
            return db.sql("SELECT " + DELIVERY_FIELDS + " FROM deliveries WHERE order_id = ?")
                    .param(input.orderId()).query(Delivery.class).single();
        }
        Delivery delivery = inserted.get();
        recordTransition(null, delivery, actor, "CREATED", "DeliveryCreated");
        return delivery;
    }

    Snapshot delivery(UUID id, Actor actor) {
        return transactions.execute(transaction -> {
            Delivery delivery = readDelivery(id, " FOR SHARE");
            checkDeliveryAccess(delivery, actor);
            List<History> history = db.sql("""
                    SELECT actor_id, from_status, to_status, reason, occurred_at
                    FROM delivery_history WHERE delivery_id = ? ORDER BY occurred_at, id
                    """).param(id).query(History.class).list();
            return new Snapshot(delivery, history);
        });
    }

    List<Offer> offers(UUID driverId) {
        return db.sql("""
                SELECT o.id, o.delivery_id, o.driver_id, o.round, o.status, o.expires_at
                FROM offers o JOIN deliveries d ON d.id = o.delivery_id
                WHERE o.driver_id = ? AND o.status = 'PENDING' AND o.expires_at > clock_timestamp()
                    AND d.status = 'SEARCHING' AND d.round = o.round
                ORDER BY o.expires_at, o.id
                """).param(driverId).query(Offer.class).list();
    }

    Offer decide(UUID id, Actor actor, OfferAction action) {
        UUID deliveryId = db.sql("SELECT delivery_id FROM offers WHERE id = ? AND driver_id = ?")
                .params(id, actor.id()).query(UUID.class).optional().orElseThrow(DispatchFailure::missing);
        Delivery delivery = readDelivery(deliveryId, " FOR UPDATE");
        Driver driver = lockDriver(actor.id());
        Offer offer = db.sql("SELECT " + OFFER_FIELDS + " FROM offers WHERE id = ? FOR UPDATE")
                .param(id).query(Offer.class).single();
        if ("EXPIRED".equals(offer.status())) {
            throw expired();
        }
        if (!"PENDING".equals(offer.status()) || !"SEARCHING".equals(delivery.status())
                || offer.round() != delivery.round()) {
            throw conflict("OFFER_UNAVAILABLE", "Offer is no longer pending for this round");
        }
        if (action == OfferAction.ACCEPT && (!driver.online() || active(driver.id()))) {
            if (db.sql("SELECT ? <= clock_timestamp()").param(offer.expiresAt()).query(Boolean.class).single()) {
                throw expired();
            }
            throw conflict("DRIVER_UNAVAILABLE", "Driver must be online and have no active delivery");
        }

        String offerStatus = action == OfferAction.ACCEPT ? "ACCEPTED" : "REJECTED";
        Offer result = db.sql("""
                UPDATE offers SET status = ? WHERE id = ? AND status = 'PENDING'
                    AND expires_at > clock_timestamp() RETURNING
                """ + OFFER_FIELDS).params(offerStatus, id).query(Offer.class).optional()
                .orElseThrow(this::expired);
        if (action == OfferAction.ACCEPT) {
            Delivery assigned = update(delivery, "ASSIGNED", driver.id(), delivery.round(), false);
            setIdle(driver.id(), false);
            cancelPending(delivery.id());
            recordTransition(delivery, assigned, actor.id(), "OFFER_ACCEPTED", "DeliveryAssigned");
        } else {
            Delivery searching = update(delivery, "SEARCHING", null, delivery.round(), true);
            event(searching, "OfferRejected", result);
        }
        return result;
    }

    Delivery transition(UUID id, Actor actor, DeliveryAction action) {
        Delivery before = readDelivery(id, " FOR UPDATE");
        checkDeliveryAccess(before, actor);
        if (before.driverId() != null && ("ASSIGNED".equals(before.status()) || "PICKED_UP".equals(before.status()))) {
            lockDriver(before.driverId());
        }

        Delivery after = switch (action) {
            case PICKUP -> {
                requireStatus(before, "ASSIGNED");
                yield update(before, "PICKED_UP", actor.id(), before.round(), false);
            }
            case COMPLETE -> {
                requireStatus(before, "PICKED_UP");
                Delivery completed = update(before, "DELIVERED", actor.id(), before.round(), false);
                setIdle(actor.id(), true);
                yield completed;
            }
            case WITHDRAW -> {
                requireStatus(before, "ASSIGNED");
                Delivery searching = update(before, "SEARCHING", null, before.round() + 1, true);
                setIdle(actor.id(), true);
                yield searching;
            }
            case CANCEL -> {
                if (!"SEARCHING".equals(before.status()) && !"ASSIGNED".equals(before.status())) {
                    throw conflict("INVALID_TRANSITION", "Cancellation is allowed before pickup; after pickup contact support");
                }
                Delivery cancelled = update(before, "CANCELLED", null, before.round(), false);
                cancelPending(id);
                if (before.driverId() != null) {
                    setIdle(before.driverId(), true);
                }
                yield cancelled;
            }
        };
        String type = switch (action) {
            case PICKUP -> "DeliveryPickedUp";
            case COMPLETE -> "DeliveryCompleted";
            case WITHDRAW -> "DeliveryWithdrawn";
            case CANCEL -> "DeliveryCancelled";
        };
        recordTransition(before, after, actor.id(), action.name(), type);
        return after;
    }

    private Driver lockDriver(UUID id) {
        return db.sql("SELECT id, vehicle, online, session_id, version FROM drivers WHERE id = ? FOR UPDATE")
                .param(id).query(Driver.class).optional().orElseThrow(DispatchFailure::missing);
    }

    private Delivery readDelivery(UUID id, String lock) {
        return db.sql("SELECT " + DELIVERY_FIELDS + " FROM deliveries WHERE id = ?" + lock)
                .param(id).query(Delivery.class).optional().orElseThrow(DispatchFailure::missing);
    }

    private void checkDeliveryAccess(Delivery delivery, Actor actor) {
        if (!actor.operator() && !actor.id().equals(delivery.driverId())) {
            throw missing();
        }
    }

    private boolean active(UUID driverId) {
        return db.sql("""
                SELECT EXISTS (SELECT 1 FROM deliveries WHERE driver_id = ? AND status IN ('ASSIGNED', 'PICKED_UP'))
                """).param(driverId).query(Boolean.class).single();
    }

    private void setIdle(UUID driverId, boolean idle) {
        db.sql("""
                UPDATE drivers SET idle_since = CASE WHEN online AND ? THEN clock_timestamp() END,
                    version = version + 1 WHERE id = ?
                """).params(idle, driverId).update();
    }

    private void cancelPending(UUID id) {
        db.sql("UPDATE offers SET status = 'CANCELLED' WHERE delivery_id = ? AND status = 'PENDING'")
                .param(id).update();
    }

    private Delivery update(Delivery old, String status, UUID driverId, int round, boolean due) {
        return db.sql("""
                UPDATE deliveries SET status = ?, driver_id = ?, round = ?, version = version + 1,
                    next_attempt_at = CASE WHEN ? THEN clock_timestamp() END, updated_at = clock_timestamp()
                WHERE id = ? RETURNING
                """ + DELIVERY_FIELDS).params(status, driverId, round, due, old.id()).query(Delivery.class).single();
    }

    private void requireStatus(Delivery delivery, String status) {
        if (!status.equals(delivery.status())) {
            throw conflict("INVALID_TRANSITION", "Operation requires " + status);
        }
    }

    private DispatchFailure expired() {
        return new DispatchFailure(HttpStatus.GONE, "OFFER_EXPIRED", "Offer deadline has passed");
    }

    private void recordTransition(Delivery before, Delivery after, UUID actor, String reason, String type) {
        db.sql("""
                INSERT INTO delivery_history (id, delivery_id, actor_id, from_status, to_status, reason, occurred_at)
                VALUES (?, ?, ?, ?, ?, ?, clock_timestamp())
                """).params(UUID.randomUUID(), after.id(), actor, before == null ? null : before.status(),
                        after.status(), reason).update();
        event(after, type, after);
    }

    void event(Delivery delivery, String type, Object payload) {
        event(delivery.id(), delivery.version(), type, payload);
    }

    private void event(UUID aggregateId, long version, String type, Object payload) {
        UUID eventId = UUID.randomUUID();
        OffsetDateTime now = db.sql("SELECT clock_timestamp()").query(OffsetDateTime.class).single();
        String body = encode(Map.of("eventId", eventId, "type", type, "schemaVersion", 1,
                "aggregateId", aggregateId, "aggregateVersion", version, "occurredAt", now,
                "traceId", UUID.randomUUID(), "payload", payload));
        db.sql("""
                INSERT INTO outbox (event_id, aggregate_id, aggregate_version, type, payload, created_at)
                VALUES (?, ?, ?, ?, CAST(? AS jsonb), ?)
                """).params(eventId, aggregateId, version, type, body, now).update();
    }

    private String encode(Object value) {
        try {
            return json.writeValueAsString(value);
        } catch (JsonProcessingException error) {
            throw new IllegalStateException("Failed to serialize dispatch data", error);
        }
    }

    private JsonNode decode(String value) {
        try {
            return json.readTree(value);
        } catch (JsonProcessingException error) {
            throw new IllegalStateException("Failed to deserialize stored response", error);
        }
    }
}
