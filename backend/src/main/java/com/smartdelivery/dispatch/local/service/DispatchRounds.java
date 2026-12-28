package com.smartdelivery.dispatch.local.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartdelivery.dispatch.local.model.DispatchModels.CandidateReason;
import com.smartdelivery.dispatch.local.model.DispatchModels.Delivery;
import com.smartdelivery.dispatch.local.model.DispatchModels.Driver;
import com.smartdelivery.dispatch.local.model.DispatchModels.Offer;
import com.smartdelivery.dispatch.local.model.DispatchModels.Point;
import com.smartdelivery.dispatch.local.model.DispatchModels.SearchOutcome;
import com.smartdelivery.dispatch.local.model.DispatchModels.Vehicle;
import com.smartdelivery.dispatch.local.model.DispatchScoring;
import com.smartdelivery.dispatch.local.model.DispatchScoring.Inputs;
import com.smartdelivery.dispatch.local.model.LocationIndexUnavailableException;
import com.smartdelivery.dispatch.local.model.LocationModels.NearbyCandidate;
import com.smartdelivery.dispatch.local.repository.DispatchRepository;
import com.smartdelivery.dispatch.local.repository.DispatchRepository.NewCandidate;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * A due delivery is evaluated under its row lock. Candidate drivers are locked
 * in UUID order, then ranked by the pure scoring function. Every search and
 * candidate is recorded for GET /dispatch/{id}/decisions.
 */
@Service
@Profile("demo")
public class DispatchRounds {
    private static final Logger LOGGER = LoggerFactory.getLogger(DispatchRounds.class);
    private static final int BATCH_SIZE = 16;
    private static final String SEARCH_WINDOW_REASON = "SEARCH_WINDOW_EXHAUSTED";

    private final DispatchRepository repository;
    private final LocalDispatchService dispatch;
    private final TransactionTemplate transactions;
    private final LocationIndex locationIndex;
    private final LocationPolicy locationPolicy;
    private final RouteEstimator routeEstimator;
    private final DispatchSettings settings;
    private final ObjectMapper json;

    DispatchRounds(DispatchRepository repository, LocalDispatchService dispatch, TransactionTemplate transactions,
            LocationIndex locationIndex, LocationPolicy locationPolicy, RouteEstimator routeEstimator,
            DispatchSettings settings, ObjectMapper json) {
        this.repository = repository;
        this.dispatch = dispatch;
        this.transactions = transactions;
        this.locationIndex = locationIndex;
        this.locationPolicy = locationPolicy;
        this.routeEstimator = routeEstimator;
        this.settings = settings;
        this.json = json;
    }

    private record Assessment(
            NearbyCandidate candidate,
            Driver driver,
            CandidateReason reason,
            DispatchScoring.Result scoring,
            Double etaPickupSeconds,
            Double etaDropoffSeconds,
            Double prepRemainingSeconds,
            Double idleSeconds,
            double distanceMeters) {
        boolean eligible() { return scoring != null; }
    }

    public void dispatchDueDeliveries() {
        for (int processed = 0; processed < BATCH_SIZE; processed++) {
            if (!Boolean.TRUE.equals(transactions.execute(transaction -> repository.lockNextDueDelivery()
                    .map(delivery -> {
                        dispatchLocked(delivery);
                        return true;
                    }).orElse(false)))) {
                return;
            }
        }
    }

    private void dispatchLocked(Delivery initial) {
        UUID id = initial.id();
        Delivery delivery = initial;
        for (Offer offer : repository.expireOffers(id)) {
            delivery = repository.advanceDispatchVersion(id, delivery.round());
            dispatch.event(delivery, "OfferExpired", offer);
        }

        var pending = repository.earliestPendingDeadline(id, delivery.round());
        if (pending.isPresent()) {
            repository.schedule(id, pending.get());
            return;
        }

        OffsetDateTime now = repository.now();
        if (!now.isBefore(delivery.searchDeadlineAt())) {
            failSearch(delivery, SearchOutcome.WINDOW_EXHAUSTED, now);
            return;
        }

        List<Integer> radii = settings.radiiMeters();
        int startIndex = firstRadiusAtOrAbove(radii, delivery.searchRadiusM());
        if (startIndex >= radii.size()) {
            failSearch(delivery, SearchOutcome.WINDOW_EXHAUSTED, now);
            return;
        }

        Set<UUID> evaluatedDriverIds = new HashSet<>();
        Set<UUID> attemptedDriverIds = repository.attemptedDriverIds(id);
        for (int index = startIndex; index < radii.size(); index++) {
            int radius = radii.get(index);
            if (delivery.searchRadiusM() != radius) {
                repository.setSearchRadius(id, radius);
            }
            now = repository.now();
            if (!now.isBefore(delivery.searchDeadlineAt())) {
                failSearch(delivery, SearchOutcome.WINDOW_EXHAUSTED, now);
                return;
            }

            List<NearbyCandidate> located;
            try {
                located = locationIndex.nearby(delivery.pickupLat(), delivery.pickupLon(), radius);
            } catch (LocationIndexUnavailableException error) {
                repository.insertAttempt(id, delivery.round(), radius, SearchOutcome.INDEX_UNAVAILABLE,
                        "LOCATION_INDEX_UNAVAILABLE", now);
                repository.schedule(id, nextRetry(now, delivery.searchDeadlineAt()));
                LOGGER.warn("Location index unavailable while dispatching delivery {}; retrying without expanding radius",
                        id, error);
                return;
            }

            List<NearbyCandidate> newCandidates = located.stream()
                    .filter(candidate -> !evaluatedDriverIds.contains(candidate.driverId()))
                    .toList();
            if (newCandidates.isEmpty()) {
                if (located.isEmpty()) {
                    repository.insertAttempt(id, delivery.round(), radius, SearchOutcome.NO_CANDIDATES,
                            "NO_VALID_LOCATION_IN_RADIUS", now);
                }
                if (index + 1 < radii.size()) {
                    continue;
                }
                repository.schedule(id, nextRetry(now, delivery.searchDeadlineAt()));
                return;
            }

            Map<UUID, Driver> lockedById = new HashMap<>();
            List<UUID> candidateIds = newCandidates.stream().map(NearbyCandidate::driverId)
                    .distinct().sorted().toList();
            for (Driver driver : repository.lockDrivers(candidateIds)) {
                lockedById.put(driver.id(), driver);
            }

            List<Assessment> assessments = new ArrayList<>();
            int eligibleCount = 0;
            for (NearbyCandidate candidate : newCandidates) {
                evaluatedDriverIds.add(candidate.driverId());
                Driver driver = lockedById.get(candidate.driverId());
                Assessment assessment = assess(delivery, candidate, driver, attemptedDriverIds, now,
                        eligibleCount);
                if (assessment.eligible()) {
                    eligibleCount++;
                }
                assessments.add(assessment);
            }

            List<Assessment> eligible = assessments.stream().filter(Assessment::eligible)
                    .filter(assessment -> assessment.reason() == null)
                    .sorted(Comparator.comparingDouble((Assessment value) -> value.scoring().score()).reversed()
                            .thenComparing(Comparator.comparingDouble(
                                    (Assessment value) -> value.idleSeconds()).reversed())
                            .thenComparing(value -> value.driver().id()))
                    .toList();

            if (eligibleCount == 0) {
                recordAttempt(id, delivery.round(), radius, SearchOutcome.NO_CANDIDATES,
                        "NO_ELIGIBLE_CANDIDATE", assessments, Set.of(), now);
                if (index + 1 < radii.size()) {
                    continue;
                }
                repository.schedule(id, nextRetry(now, delivery.searchDeadlineAt()));
                return;
            }

            int offerRound = Math.max(delivery.round(), repository.nextOfferRound(id));
            OffsetDateTime deadline = now.plusSeconds(settings.offerSeconds());
            List<Assessment> selected = eligible.subList(0,
                    Math.min(settings.parallelOffers(), eligible.size()));
            Set<UUID> selectedIds = new HashSet<>();
            for (Assessment candidate : selected) {
                selectedIds.add(candidate.driver().id());
            }
            recordAttempt(id, offerRound, radius, SearchOutcome.OFFERED, null, assessments, selectedIds, now);

            for (Assessment candidate : selected) {
                String details = encode(candidate.scoring());
                Offer offer = repository.insertOffer(id, candidate.driver().id(), offerRound, deadline,
                        candidate.scoring().score(), details);
                Delivery updated = repository.advanceDispatchVersion(id, offerRound);
                dispatch.event(updated, "OfferCreated", offerCreatedPayload(offer, candidate.scoring()));
            }
            repository.schedule(id, deadline);
            return;
        }
        repository.schedule(id, nextRetry(now, delivery.searchDeadlineAt()));
    }

    private Assessment assess(Delivery delivery, NearbyCandidate candidate, Driver driver,
            Set<UUID> attemptedDriverIds, OffsetDateTime now, int eligibleCount) {
        if (driver == null) {
            return ineligible(candidate, null, CandidateReason.LOCKED_BY_OTHER_DISPATCH);
        }
        if (!driver.online()) {
            return ineligible(candidate, driver, CandidateReason.OFFLINE);
        }
        if (driver.sessionId() == null || !driver.sessionId().equals(candidate.sessionId())) {
            return ineligible(candidate, driver, CandidateReason.SESSION_MISMATCH);
        }
        if (!locationPolicy.isFresh(candidate.capturedAt(), now.toInstant())) {
            return ineligible(candidate, driver, CandidateReason.STALE_LOCATION);
        }
        if (attemptedDriverIds.contains(driver.id())) {
            return ineligible(candidate, driver, CandidateReason.ALREADY_TRIED);
        }
        if (!matchesVehicle(delivery.requiredVehicle(), driver.vehicle())) {
            return ineligible(candidate, driver, CandidateReason.VEHICLE_MISMATCH);
        }
        if (repository.driverHasActiveDelivery(driver.id())) {
            return ineligible(candidate, driver, CandidateReason.DRIVER_BUSY);
        }
        if (eligibleCount >= settings.maxCandidates()) {
            return ineligible(candidate, driver, CandidateReason.ELIGIBLE_LIMIT);
        }

        Point pickup = new Point(delivery.pickupLat(), delivery.pickupLon());
        Point dropoff = new Point(delivery.dropoffLat(), delivery.dropoffLon());
        Point driverPoint = new Point(candidate.lat(), candidate.lon());
        Vehicle vehicle = Vehicle.valueOf(driver.vehicle());
        RouteEstimator.Estimate toPickup = routeEstimator.estimate(driverPoint, pickup, vehicle);
        RouteEstimator.Estimate toDropoff = routeEstimator.estimate(pickup, dropoff, vehicle);
        double prepRemaining = Math.max(0,
                Duration.between(now, delivery.readyAt()).toMillis() / 1000.0);
        double idleSeconds = driver.idleSince() == null ? 0
                : Math.max(0, Duration.between(driver.idleSince(), now).toMillis() / 1000.0);
        DispatchScoring.Result scoring = DispatchScoring.evaluate(new Inputs(
                toPickup.durationSeconds(), toDropoff.durationSeconds(), prepRemaining,
                toPickup.distanceMeters(), idleSeconds, 0));
        return new Assessment(candidate, driver, null, scoring, toPickup.durationSeconds(),
                toDropoff.durationSeconds(), prepRemaining, idleSeconds, toPickup.distanceMeters());
    }

    private Assessment ineligible(NearbyCandidate candidate, Driver driver, CandidateReason reason) {
        return new Assessment(candidate, driver, reason, null, null, null, null, null,
                candidate.distanceMeters());
    }

    private void recordAttempt(UUID deliveryId, int round, int radius, SearchOutcome outcome, String detail,
            List<Assessment> assessments, Set<UUID> selectedIds, OffsetDateTime searchedAt) {
        UUID attemptId = repository.insertAttempt(deliveryId, round, radius, outcome, detail, searchedAt);
        List<Assessment> eligible = assessments.stream().filter(Assessment::eligible)
                .filter(assessment -> assessment.reason() == null)
                .sorted(Comparator.comparingDouble((Assessment value) -> value.scoring().score()).reversed()
                        .thenComparing(Comparator.comparingDouble(
                                (Assessment value) -> value.idleSeconds()).reversed())
                        .thenComparing(value -> value.driver().id()))
                .toList();
        Map<UUID, Integer> rankings = new HashMap<>();
        for (int rank = 0; rank < eligible.size(); rank++) {
            rankings.put(eligible.get(rank).driver().id(), rank + 1);
        }
        for (Assessment assessment : assessments) {
            boolean isEligible = assessment.eligible() && assessment.reason() == null;
            boolean selected = isEligible && selectedIds.contains(assessment.driver().id());
            String reason = isEligible ? (selected ? CandidateReason.SELECTED.name() : CandidateReason.NOT_SELECTED.name())
                    : assessment.reason().name();
            DispatchScoring.Result scoring = isEligible ? assessment.scoring() : null;
            repository.insertCandidate(attemptId, new NewCandidate(
                    assessment.candidate().driverId(), isEligible, selected, reason,
                    isEligible ? rankings.get(assessment.driver().id()) : null,
                    assessment.distanceMeters(),
                    assessment.etaPickupSeconds(), assessment.etaDropoffSeconds(),
                    assessment.prepRemainingSeconds(), assessment.idleSeconds(),
                    scoring == null ? null : scoring.score(),
                    scoring == null ? null : encode(scoring)));
        }
    }

    private void failSearch(Delivery delivery, SearchOutcome outcome, OffsetDateTime now) {
        repository.insertAttempt(delivery.id(), delivery.round(), delivery.searchRadiusM(), outcome,
                SEARCH_WINDOW_REASON, now);
        Delivery failed = repository.failSearch(delivery.id(), SEARCH_WINDOW_REASON);
        dispatch.recordTransition(delivery, failed, null, SEARCH_WINDOW_REASON, "DeliverySearchFailed");
    }

    private OffsetDateTime nextRetry(OffsetDateTime now, OffsetDateTime searchDeadline) {
        OffsetDateTime retry = now.plusSeconds(settings.retrySeconds());
        return retry.isBefore(searchDeadline) ? retry : searchDeadline;
    }

    private int firstRadiusAtOrAbove(List<Integer> radii, int currentRadius) {
        for (int index = 0; index < radii.size(); index++) {
            if (radii.get(index) >= currentRadius) {
                return index;
            }
        }
        return radii.size() - 1;
    }

    private boolean matchesVehicle(String requiredVehicle, String vehicle) {
        return "ANY".equals(requiredVehicle) || requiredVehicle.equals(vehicle);
    }

    private Map<String, Object> offerCreatedPayload(Offer offer, DispatchScoring.Result scoring) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("id", offer.id());
        payload.put("deliveryId", offer.deliveryId());
        payload.put("driverId", offer.driverId());
        payload.put("round", offer.round());
        payload.put("status", offer.status());
        payload.put("expiresAt", offer.expiresAt());
        payload.put("score", scoring.score());
        payload.put("scoreDetails", scoring);
        return payload;
    }

    private String encode(Object value) {
        try {
            return json.writeValueAsString(value);
        } catch (JsonProcessingException error) {
            throw new IllegalStateException("Failed to serialize dispatch decision", error);
        }
    }
}
