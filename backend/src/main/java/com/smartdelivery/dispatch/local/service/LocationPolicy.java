package com.smartdelivery.dispatch.local.service;

import com.smartdelivery.dispatch.local.model.LocationModels.IngestOutcome;
import java.time.Duration;
import java.time.Instant;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/** The freshness window applied to GPS captures before indexing and again before selection. */
@Component
@Profile("demo")
public class LocationPolicy {
    private final Duration maxAge;
    private final Duration maxFutureSkew;

    public LocationPolicy(
            @Value("${dispatch.location.max-age-seconds}") long maxAgeSeconds,
            @Value("${dispatch.location.max-future-skew-seconds}") long maxFutureSkewSeconds) {
        if (maxAgeSeconds < 1 || maxFutureSkewSeconds < 0) {
            throw new IllegalArgumentException("Location age must be positive and future skew non-negative");
        }
        this.maxAge = Duration.ofSeconds(maxAgeSeconds);
        this.maxFutureSkew = Duration.ofSeconds(maxFutureSkewSeconds);
    }

    /** Returns the reason a capture is outside the window, or null when it is fresh. */
    public IngestOutcome check(Instant capturedAt, Instant now) {
        if (capturedAt.isBefore(now.minus(maxAge))) {
            return IngestOutcome.STALE_CAPTURE;
        }
        if (capturedAt.isAfter(now.plus(maxFutureSkew))) {
            return IngestOutcome.FUTURE_CAPTURE;
        }
        return null;
    }

    public boolean isFresh(Instant capturedAt, Instant now) {
        return check(capturedAt, now) == null;
    }

    public Duration maxAge() { return maxAge; }
    public Duration maxFutureSkew() { return maxFutureSkew; }
}
