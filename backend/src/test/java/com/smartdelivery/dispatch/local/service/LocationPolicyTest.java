package com.smartdelivery.dispatch.local.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.smartdelivery.dispatch.local.model.LocationModels.IngestOutcome;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class LocationPolicyTest {
    private final Instant now = Instant.parse("2026-12-28T15:00:00Z");
    private final LocationPolicy policy = new LocationPolicy(30, 5);

    @Test
    void acceptsCapturesExactlyOnBothEdgesOfTheWindow() {
        assertThat(policy.check(now.minusSeconds(30), now)).isNull();
        assertThat(policy.check(now.plusSeconds(5), now)).isNull();
        assertThat(policy.isFresh(now.minusSeconds(30), now)).isTrue();
        assertThat(policy.isFresh(now.plusSeconds(5), now)).isTrue();
    }

    @Test
    void rejectsCapturesBeyondThirtySecondsOrMoreThanFiveSecondsInTheFuture() {
        assertThat(policy.check(now.minusSeconds(30).minusNanos(1), now))
                .isEqualTo(IngestOutcome.STALE_CAPTURE);
        assertThat(policy.check(now.minusSeconds(31), now)).isEqualTo(IngestOutcome.STALE_CAPTURE);
        assertThat(policy.check(now.plusSeconds(5).plusNanos(1), now))
                .isEqualTo(IngestOutcome.FUTURE_CAPTURE);
        assertThat(policy.check(now.plusSeconds(6), now)).isEqualTo(IngestOutcome.FUTURE_CAPTURE);
    }
}
