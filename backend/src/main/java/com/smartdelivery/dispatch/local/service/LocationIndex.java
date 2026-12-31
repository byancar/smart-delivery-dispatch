package com.smartdelivery.dispatch.local.service;

import com.smartdelivery.dispatch.local.model.LocationModels.LocationResult;
import com.smartdelivery.dispatch.local.model.LocationModels.LocationUpdate;
import com.smartdelivery.dispatch.local.model.LocationModels.NearbyCandidate;
import java.util.List;
import java.util.UUID;

/** Geographic index port. Redis GEO is the Stage 3 adapter; the selector only sees this contract. */
public interface LocationIndex {
    java.util.Optional<LatestLocation> latest(UUID driverId);

    record LatestLocation(UUID sessionId, long sequence, java.time.Instant capturedAt, double lat, double lon) {}

    LocationResult store(LocationUpdate update);

    /** Publishes the current availability session generation; a null session closes the driver's session. */
    void synchronizeSession(UUID driverId, UUID sessionId, long generation);

    /** Returns valid, fresh locations inside the radius, ordered by distance from the pickup point. */
    List<NearbyCandidate> nearby(double lat, double lon, int radiusMeters);
}
