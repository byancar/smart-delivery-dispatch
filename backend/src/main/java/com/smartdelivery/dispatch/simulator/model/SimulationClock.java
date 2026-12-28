package com.smartdelivery.dispatch.simulator.model;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

/** Mutable clock for deterministic domain simulations; it never reads the wall clock. */
public final class SimulationClock extends Clock {
    private Instant now;
    private final ZoneId zone;

    public SimulationClock(Instant initial) {
        this(initial, ZoneOffset.UTC);
    }

    private SimulationClock(Instant now, ZoneId zone) {
        this.now = now;
        this.zone = zone;
    }

    public void advance(Duration duration) {
        if (duration.isNegative()) {
            throw new IllegalArgumentException("Simulated time cannot move backwards");
        }
        now = now.plus(duration);
    }

    public void moveTo(Instant target) {
        if (target.isBefore(now)) {
            throw new IllegalArgumentException("Simulated time cannot move backwards");
        }
        now = target;
    }

    @Override
    public ZoneId getZone() {
        return zone;
    }

    @Override
    public Clock withZone(ZoneId newZone) {
        return new SimulationClock(now, newZone);
    }

    @Override
    public Instant instant() {
        return now;
    }
}
