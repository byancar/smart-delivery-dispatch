package com.smartdelivery.dispatch.local.model;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

public final class DispatchModels {
    private DispatchModels() {}

    public enum Vehicle { BICYCLE, MOTORCYCLE, CAR }
    public enum RequiredVehicle { ANY, BICYCLE, MOTORCYCLE, CAR }
    public enum OfferAction { ACCEPT, REJECT }
    public enum DeliveryAction { WITHDRAW, PICKUP, COMPLETE, CANCEL }
    public enum SearchOutcome { OFFERED, NO_CANDIDATES, INDEX_UNAVAILABLE, WINDOW_EXHAUSTED }
    public enum CandidateReason {
        SELECTED,
        NOT_SELECTED,
        OFFLINE,
        SESSION_MISMATCH,
        VEHICLE_MISMATCH,
        DRIVER_BUSY,
        ALREADY_TRIED,
        STALE_LOCATION,
        LOCKED_BY_OTHER_DISPATCH,
        ELIGIBLE_LIMIT
    }

    public record Actor(UUID id, boolean operator) {}
    public record Point(double lat, double lon) {}
    public record CreateDelivery(UUID orderId, Point pickup, Point dropoff, OffsetDateTime readyAt,
                                 RequiredVehicle requiredVehicle) {}
    public record Driver(UUID id, String vehicle, boolean online, UUID sessionId, long version,
                         OffsetDateTime idleSince) {}
    public record Delivery(UUID id, UUID orderId, UUID driverId, String status, String requiredVehicle,
                           int round, long version, double pickupLat, double pickupLon,
                           double dropoffLat, double dropoffLon, OffsetDateTime readyAt,
                           OffsetDateTime searchDeadlineAt, int searchRadiusM,
                           String searchFailureReason) {}
    public record Offer(UUID id, UUID deliveryId, UUID driverId, int round, String status,
                        OffsetDateTime expiresAt) {}
    public record History(UUID actorId, String fromStatus, String toStatus, String reason,
                          OffsetDateTime occurredAt) {}
    public record Snapshot(Delivery delivery, List<History> history) {}

    public record CandidateEvaluation(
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
            JsonNode scoreDetails) {}

    public record DecisionAttempt(
            UUID id,
            int round,
            int radiusMeters,
            String outcome,
            String detail,
            OffsetDateTime searchedAt,
            List<CandidateEvaluation> candidates) {}

    public record DecisionReport(
            UUID deliveryId,
            String status,
            int round,
            OffsetDateTime searchDeadlineAt,
            int searchRadiusM,
            String scoringStrategy,
            String weightsVersion,
            DispatchScoring.Weights weights,
            List<DecisionAttempt> attempts) {}
}
