package com.smartdelivery.dispatch.simulator.model;

import com.smartdelivery.dispatch.local.model.DispatchScoring;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class SimulationModels {
    private SimulationModels() {}

    public enum Choice { ACCEPT, REJECT, EXPIRE }

    public record ScenarioDriver(
            String id,
            String label,
            double distanceMeters,
            double etaPickupSeconds,
            double idleSeconds) {}

    public record RankingEntry(
            String driverId,
            String label,
            double score,
            DispatchScoring.Result scoreDetails) {}

    public record Round(
            int round,
            String driverId,
            String label,
            double score,
            DispatchScoring.Result scoreDetails,
            List<RankingEntry> ranking,
            Instant offeredAt,
            Instant expiresAt,
            String outcome,
            Instant resolvedAt) {}

    public record Report(
            long seed,
            UUID orderId,
            int initialRadiusMeters,
            Instant startedAt,
            Instant endedAt,
            String finalStatus,
            String failureReason,
            List<Round> rounds) {}
}
