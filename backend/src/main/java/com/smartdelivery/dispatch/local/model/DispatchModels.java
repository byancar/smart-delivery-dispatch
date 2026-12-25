package com.smartdelivery.dispatch.local.model;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

public final class DispatchModels {
    private DispatchModels() {}

    public enum Vehicle { BICYCLE, MOTORCYCLE, CAR }
    public enum RequiredVehicle { ANY, BICYCLE, MOTORCYCLE, CAR }
    public enum OfferAction { ACCEPT, REJECT }
    public enum DeliveryAction { WITHDRAW, PICKUP, COMPLETE, CANCEL }

    public record Actor(UUID id, boolean operator) {}
    public record Point(double lat, double lon) {}
    public record CreateDelivery(UUID orderId, Point pickup, Point dropoff, OffsetDateTime readyAt,
                                 RequiredVehicle requiredVehicle) {}
    public record Driver(UUID id, String vehicle, boolean online, UUID sessionId, long version) {}
    public record Delivery(UUID id, UUID orderId, UUID driverId, String status, String requiredVehicle,
                           int round, long version) {}
    public record Offer(UUID id, UUID deliveryId, UUID driverId, int round, String status,
                        OffsetDateTime expiresAt) {}
    public record History(UUID actorId, String fromStatus, String toStatus, String reason,
                          OffsetDateTime occurredAt) {}
    public record Snapshot(Delivery delivery, List<History> history) {}
}
