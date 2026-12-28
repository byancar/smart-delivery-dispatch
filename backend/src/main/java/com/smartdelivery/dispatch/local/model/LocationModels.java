package com.smartdelivery.dispatch.local.model;

import com.smartdelivery.dispatch.local.model.DispatchModels.Point;
import java.time.Instant;
import java.util.UUID;

public final class LocationModels {
    private LocationModels() {}

    public enum IngestOutcome {
        ACCEPTED,
        OUT_OF_ORDER,
        SESSION_MISMATCH,
        STALE_CAPTURE,
        FUTURE_CAPTURE
    }

    public record LocationUpdate(
            UUID driverId,
            UUID sessionId,
            long generation,
            long sequence,
            Instant capturedAt,
            Point point) {}

    public record LocationResult(
            boolean applied,
            IngestOutcome outcome,
            UUID sessionId,
            long sequence,
            Instant capturedAt) {}

    public record NearbyCandidate(
            UUID driverId,
            double distanceMeters,
            UUID sessionId,
            long sequence,
            long generation,
            Instant capturedAt,
            double lat,
            double lon) {}
}
