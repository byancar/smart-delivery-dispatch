package com.smartdelivery.dispatch.local.service;

import com.smartdelivery.dispatch.local.model.DispatchFailure;
import com.smartdelivery.dispatch.local.model.DispatchModels.Actor;
import com.smartdelivery.dispatch.local.model.DispatchModels.Driver;
import com.smartdelivery.dispatch.local.model.DispatchModels.Point;
import com.smartdelivery.dispatch.local.model.LocationModels.IngestOutcome;
import com.smartdelivery.dispatch.local.model.LocationModels.LocationResult;
import com.smartdelivery.dispatch.local.model.LocationModels.LocationUpdate;
import com.smartdelivery.dispatch.local.repository.DispatchRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

@Service
@Profile("demo")
public class LocationService {
    private final DispatchRepository repository;
    private final LocationIndex index;
    private final LocationPolicy policy;
    private final Clock clock = Clock.systemUTC();

    public LocationService(DispatchRepository repository, LocationIndex index, LocationPolicy policy) {
        this.repository = repository;
        this.index = index;
        this.policy = policy;
    }

    public LocationIndex.LatestLocation latest(UUID driverId) {
        Driver driver = repository.findDriver(driverId).orElseThrow(DispatchFailure::missing);
        if (!driver.online()) {
            throw DispatchFailure.missing();
        }
        return index.latest(driverId).filter(point -> point.sessionId().equals(driver.sessionId())
                && policy.isFresh(point.capturedAt(), clock.instant())).orElseThrow(DispatchFailure::missing);
    }

    public LocationResult ingest(Actor actor, UUID sessionId, long sequence, Instant capturedAt, Point point) {
        return ingest(actor.id(), sessionId, sequence, capturedAt, point);
    }

    public LocationResult ingest(UUID driverId, UUID sessionId, long sequence, Instant capturedAt, Point point) {
        Driver driver = repository.findDriver(driverId).orElseThrow(DispatchFailure::missing);
        if (!driver.online() || driver.sessionId() == null || !driver.sessionId().equals(sessionId)) {
            return rejected(IngestOutcome.SESSION_MISMATCH, sessionId, sequence, capturedAt);
        }
        IngestOutcome timeCheck = policy.check(capturedAt, clock.instant());
        if (timeCheck != null) {
            return rejected(timeCheck, sessionId, sequence, capturedAt);
        }
        return index.store(new LocationUpdate(driver.id(), sessionId, driver.version(), sequence, capturedAt, point));
    }

    private LocationResult rejected(IngestOutcome outcome, UUID sessionId, long sequence, Instant capturedAt) {
        return new LocationResult(false, outcome, sessionId, sequence, capturedAt);
    }
}
