package com.smartdelivery.dispatch.messaging.model;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.Instant;
import java.util.UUID;

public final class MessagingModels {
    private MessagingModels() {}

    public static final String DELIVERIES = "delivery.events";
    public static final String LOCATIONS = "driver.location.updated";
    public static final String NOTIFICATIONS = "dispatch-notifications-v1";
    public static final String LOCATION_INDEX = "dispatch-location-v1";

    public record Event(UUID eventId, String type, int schemaVersion, UUID aggregateId,
                        Long aggregateVersion, Instant occurredAt, UUID traceId, JsonNode payload) {}
    public record PendingEvent(UUID eventId, UUID aggregateId, String body, int attempts) {}
    public record Notification(long position, UUID eventId, UUID deliveryId, long aggregateVersion, String type) {}
    public record QueuedLocation(UUID eventId, boolean queued) {}
}
