package com.smartdelivery.dispatch.local.service;

import static com.smartdelivery.dispatch.local.model.DispatchFailure.conflict;
import static com.smartdelivery.dispatch.local.model.DispatchFailure.missing;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartdelivery.dispatch.local.model.DispatchFailure;
import com.smartdelivery.dispatch.local.model.DispatchFailure.Kind;
import com.smartdelivery.dispatch.local.model.DispatchModels.Actor;
import com.smartdelivery.dispatch.local.model.DispatchModels.CreateDelivery;
import com.smartdelivery.dispatch.local.model.DispatchModels.DecisionReport;
import com.smartdelivery.dispatch.local.model.DispatchModels.Delivery;
import com.smartdelivery.dispatch.local.model.DispatchModels.DeliveryAction;
import com.smartdelivery.dispatch.local.model.DispatchModels.Driver;
import com.smartdelivery.dispatch.local.model.DispatchModels.Offer;
import com.smartdelivery.dispatch.local.model.DispatchModels.OfferAction;
import com.smartdelivery.dispatch.local.model.DispatchModels.Snapshot;
import com.smartdelivery.dispatch.local.model.DispatchModels.Vehicle;
import com.smartdelivery.dispatch.local.repository.DispatchRepository;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
@Profile("demo")
public class LocalDispatchService {
    private static final String MANUAL_SUPPORT_REASON = "MANUAL_SUPPORT_REQUESTED";

    private final DispatchRepository repository;
    private final TransactionTemplate transactions;
    private final ObjectMapper json;
    private final DispatchSettings settings;
    private final LocationIndex locationIndex;

    public LocalDispatchService(DispatchRepository repository, TransactionTemplate transactions, ObjectMapper json,
            DispatchSettings settings, LocationIndex locationIndex) {
        this.repository = repository;
        this.transactions = transactions;
        this.json = json;
        this.settings = settings;
        this.locationIndex = locationIndex;
    }

    public record CommandResult(int status, JsonNode body) {}

    public CommandResult command(Actor actor, String operation, String key, Object input,
            int status, Supplier<?> effect) {
        return executeCommand(actor, operation, key, input,
                () -> new CommandResult(status, json.valueToTree(effect.get())));
    }

    private CommandResult executeCommand(Actor actor, String operation, String key, Object input,
            Supplier<CommandResult> effect) {
        if (key.isBlank() || key.length() > 128) {
            throw new DispatchFailure(Kind.INVALID, "INVALID_KEY", "Use an idempotency key of 1–128 characters");
        }
        String hash = LocalIdentity.hash(encode(input));
        return Objects.requireNonNull(transactions.execute(transaction -> {
            if (!repository.reserveCommand(actor.id(), operation, key, hash)) {
                var saved = repository.savedCommand(actor.id(), operation, key);
                if (!saved.requestHash().equals(hash)) {
                    throw conflict("KEY_REUSED", "Idempotency key already binds a different request");
                }
                return new CommandResult(saved.httpStatus(), decode(saved.responseBody()));
            }

            CommandResult result = effect.get();
            String body = repository.finishCommand(actor.id(), operation, key, result.status(), encode(result.body()));
            return new CommandResult(result.status(), decode(body));
        }));
    }

    public Driver register(Vehicle vehicle, String credentialHash) {
        Driver registered = repository.registerDriver(vehicle.name(), credentialHash)
                .orElseThrow(() -> conflict("CREDENTIAL_IN_USE", "Credential is already in use"));
        event(registered.id(), registered.version(), "DriverRegistered", registered);
        return registered;
    }

    public Driver availability(UUID id, boolean online) {
        Driver current = repository.lockDriver(id).orElseThrow(DispatchFailure::missing);
        if (current.online() == online) {
            return current;
        }
        Driver updated = repository.setAvailability(id, online, online ? UUID.randomUUID() : null);
        locationIndex.synchronizeSession(updated.id(), updated.sessionId(), updated.version());
        event(updated.id(), updated.version(), "DriverAvailabilityChanged", updated);
        return updated;
    }

    public Delivery create(CreateDelivery input, UUID actor) {
        var inserted = repository.insertDelivery(input, settings.searchWindowSeconds(), settings.initialRadiusM());
        if (inserted.isEmpty()) {
            return repository.deliveryForOrder(input.orderId());
        }
        Delivery delivery = inserted.get();
        recordTransition(null, delivery, actor, "CREATED", "DeliveryCreated");
        return delivery;
    }

    public Snapshot delivery(UUID id, Actor actor) {
        return transactions.execute(transaction -> {
            Delivery delivery = repository.readDelivery(id, false).orElseThrow(DispatchFailure::missing);
            checkDeliveryAccess(delivery, actor);
            return new Snapshot(delivery, repository.history(id));
        });
    }

    public record Dashboard(List<Delivery> deliveries, List<Offer> activeOffers) {}

    @org.springframework.transaction.annotation.Transactional(readOnly = true,
            isolation = org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public Dashboard dashboard() {
        return new Dashboard(repository.dashboardDeliveries(), repository.dashboardOffers());
    }

    public DecisionReport decisions(UUID id) {
        Delivery delivery = repository.readDelivery(id, false).orElseThrow(DispatchFailure::missing);
        return repository.decisionReport(delivery);
    }

    public List<Offer> offers(UUID driverId) {
        return repository.offersForDriver(driverId);
    }

    public Offer decide(UUID id, Actor actor, OfferAction action) {
        UUID deliveryId = repository.deliveryForOwnedOffer(id, actor.id()).orElseThrow(DispatchFailure::missing);
        Delivery delivery = repository.readDelivery(deliveryId, true).orElseThrow(DispatchFailure::missing);
        Driver driver = repository.lockDriver(actor.id()).orElseThrow(DispatchFailure::missing);
        Offer offer = repository.lockOffer(id);
        if ("EXPIRED".equals(offer.status())) {
            throw expired();
        }
        if (!"PENDING".equals(offer.status()) || !"SEARCHING".equals(delivery.status())
                || offer.round() != delivery.round()) {
            throw conflict("OFFER_UNAVAILABLE", "Offer is no longer pending for this round");
        }
        if (action == OfferAction.ACCEPT && (!driver.online() || repository.driverHasActiveDelivery(driver.id()))) {
            if (!offer.expiresAt().isAfter(repository.now())) {
                throw expired();
            }
            throw conflict("DRIVER_UNAVAILABLE", "Driver must be online and have no active delivery");
        }

        String offerStatus = action == OfferAction.ACCEPT ? "ACCEPTED" : "REJECTED";
        Offer result = repository.decidePendingOffer(id, offerStatus).orElseThrow(this::expired);
        if (action == OfferAction.ACCEPT) {
            Delivery assigned = repository.transition(delivery.id(), "ASSIGNED", driver.id(), delivery.round(), false);
            repository.setIdle(driver.id(), false);
            repository.cancelPendingOffers(delivery.id());
            recordTransition(delivery, assigned, actor.id(), "OFFER_ACCEPTED", "DeliveryAssigned");
        } else {
            Delivery searching = repository.advanceDispatchVersion(delivery.id(), delivery.round());
            OffsetDateTime nextAttempt = repository.earliestPendingDeadline(delivery.id(), delivery.round())
                    .orElseGet(repository::now);
            repository.schedule(delivery.id(), nextAttempt);
            event(searching, "OfferRejected", result);
        }
        return result;
    }

    public CommandResult transitionCommand(UUID id, Actor actor, String operation, String key, DeliveryAction action) {
        return executeCommand(actor, operation, key, id, () -> transition(id, actor, action));
    }

    private CommandResult transition(UUID id, Actor actor, DeliveryAction action) {
        Delivery before = repository.readDelivery(id, true).orElseThrow(DispatchFailure::missing);
        checkDeliveryAccess(before, actor);
        if (action == DeliveryAction.CANCEL && "PICKED_UP".equals(before.status())) {
            return requestManualSupport(before, actor.id());
        }
        if (before.driverId() != null && ("ASSIGNED".equals(before.status()) || "PICKED_UP".equals(before.status()))) {
            repository.lockDriver(before.driverId()).orElseThrow(DispatchFailure::missing);
        }

        Delivery after = switch (action) {
            case PICKUP -> {
                requireStatus(before, "ASSIGNED");
                yield repository.transition(id, "PICKED_UP", actor.id(), before.round(), false);
            }
            case COMPLETE -> {
                requireStatus(before, "PICKED_UP");
                Delivery completed = repository.transition(id, "DELIVERED", actor.id(), before.round(), false);
                repository.setIdle(actor.id(), true);
                yield completed;
            }
            case WITHDRAW -> {
                requireStatus(before, "ASSIGNED");
                Delivery searching = repository.transition(id, "SEARCHING", null, before.round() + 1, true);
                repository.setIdle(actor.id(), true);
                yield searching;
            }
            case CANCEL -> {
                if (!"SEARCHING".equals(before.status()) && !"ASSIGNED".equals(before.status())) {
                    throw conflict("INVALID_TRANSITION", "Cancellation is allowed before pickup");
                }
                Delivery cancelled = repository.transition(id, "CANCELLED", null, before.round(), false);
                repository.cancelPendingOffers(id);
                if (before.driverId() != null) {
                    repository.setIdle(before.driverId(), true);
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
        return new CommandResult(200, json.valueToTree(after));
    }

    private CommandResult requestManualSupport(Delivery delivery, UUID actorId) {
        // The delivery row lock serializes requests with different idempotency keys.
        if (!repository.hasHistoryReason(delivery.id(), MANUAL_SUPPORT_REASON)) {
            Delivery updated = repository.advanceDispatchVersion(delivery.id(), delivery.round());
            repository.recordTransition(delivery.id(), actorId, delivery.status(), updated.status(), MANUAL_SUPPORT_REASON);
            event(updated, "DeliveryManualSupportRequested", Map.of("deliveryId", delivery.id(), "requestedBy", actorId));
        }
        return new CommandResult(409, json.valueToTree(Map.of(
                "code", "MANUAL_SUPPORT_REQUIRED",
                "description", "Cancellation after pickup requires manual support. A request has been recorded.",
                "traceId", UUID.randomUUID().toString())));
    }

    private void checkDeliveryAccess(Delivery delivery, Actor actor) {
        if (!actor.operator() && !actor.id().equals(delivery.driverId())) {
            throw missing();
        }
    }

    private void requireStatus(Delivery delivery, String status) {
        if (!status.equals(delivery.status())) {
            throw conflict("INVALID_TRANSITION", "Operation requires " + status);
        }
    }

    private DispatchFailure expired() {
        return new DispatchFailure(Kind.EXPIRED, "OFFER_EXPIRED", "Offer deadline has passed");
    }

    void recordTransition(Delivery before, Delivery after, UUID actor, String reason, String type) {
        repository.recordTransition(after.id(), actor, before == null ? null : before.status(), after.status(), reason);
        event(after, type, after);
    }

    void event(Delivery delivery, String type, Object payload) {
        event(delivery.id(), delivery.version(), type, payload);
    }

    private void event(UUID aggregateId, long version, String type, Object payload) {
        UUID eventId = UUID.randomUUID();
        OffsetDateTime now = repository.now();
        String body = encode(Map.of("eventId", eventId, "type", type, "schemaVersion", 1,
                "aggregateId", aggregateId, "aggregateVersion", version, "occurredAt", now,
                "traceId", UUID.randomUUID(), "payload", payload));
        repository.insertEvent(eventId, aggregateId, version, type, body, now);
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
