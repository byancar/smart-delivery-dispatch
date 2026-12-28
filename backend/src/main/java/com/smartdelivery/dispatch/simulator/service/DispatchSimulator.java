package com.smartdelivery.dispatch.simulator.service;

import com.smartdelivery.dispatch.local.model.DispatchScoring;
import com.smartdelivery.dispatch.local.model.DispatchScoring.Inputs;
import com.smartdelivery.dispatch.simulator.model.SimulationClock;
import com.smartdelivery.dispatch.simulator.model.SimulationModels.Choice;
import com.smartdelivery.dispatch.simulator.model.SimulationModels.RankingEntry;
import com.smartdelivery.dispatch.simulator.model.SimulationModels.Report;
import com.smartdelivery.dispatch.simulator.model.SimulationModels.Round;
import com.smartdelivery.dispatch.simulator.model.SimulationModels.ScenarioDriver;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;

/**
 * In-memory reference simulator for Stage 3. It uses a seeded identifier and
 * the same pure score function as production dispatch; time is supplied by a
 * SimulationClock so expiry and the 120 s search window are deterministic.
 */
public final class DispatchSimulator {
    public static final Duration OFFER_LIFETIME = Duration.ofSeconds(20);
    public static final Duration DECISION_DELAY = Duration.ofSeconds(5);
    public static final Duration SEARCH_WINDOW = Duration.ofSeconds(120);
    public static final Duration RETRY_DELAY = Duration.ofSeconds(5);
    public static final List<Integer> RADII_METERS = List.of(1000, 2000, 3000, 5000, 8000);
    public static final double ETA_DROPOFF_SECONDS = 900;
    public static final double PREP_REMAINING_SECONDS = 300;
    public static final List<ScenarioDriver> REFERENCE_DRIVERS = List.of(
            new ScenarioDriver("A", "A", 300, 480, 120),
            new ScenarioDriver("B", "B", 800, 180, 600),
            new ScenarioDriver("C", "C", 1200, 300, 1200));

    private final SimulationClock clock;
    private final int initialRadiusMeters;

    public DispatchSimulator(SimulationClock clock, int initialRadiusMeters) {
        if (!RADII_METERS.contains(initialRadiusMeters)) {
            throw new IllegalArgumentException("Initial radius must be one of " + RADII_METERS);
        }
        this.clock = clock;
        this.initialRadiusMeters = initialRadiusMeters;
    }

    public Report runReferenceScenario(long seed, Function<String, Choice> choices) {
        Instant startedAt = clock.instant();
        Instant searchDeadline = startedAt.plus(SEARCH_WINDOW);
        UUID orderId = UUID.nameUUIDFromBytes(("reference-order:" + seed).getBytes(StandardCharsets.UTF_8));
        Set<String> attempted = new HashSet<>();
        List<Round> rounds = new ArrayList<>();
        int radius = initialRadiusMeters;
        int roundNumber = 0;

        while (true) {
            if (!clock.instant().isBefore(searchDeadline)) {
                return report(seed, orderId, startedAt, "FAILED", "SEARCH_WINDOW_EXHAUSTED", rounds);
            }
            List<RankingEntry> ranking = ranking(radius, attempted);
            if (ranking.isEmpty()) {
                int nextRadius = nextRadius(radius);
                if (nextRadius > radius) {
                    radius = nextRadius;
                    continue;
                }
                if (clock.instant().plus(RETRY_DELAY).isBefore(searchDeadline)) {
                    clock.advance(RETRY_DELAY);
                    continue;
                }
                clock.moveTo(searchDeadline);
                return report(seed, orderId, startedAt, "FAILED", "SEARCH_WINDOW_EXHAUSTED", rounds);
            }

            // One offer per round. All candidates in the ranking are scored before
            // choosing the first one, which is what makes the explanation auditable.
            RankingEntry winner = ranking.getFirst();
            roundNumber++;
            Instant offeredAt = clock.instant();
            Instant expiresAt = offeredAt.plus(OFFER_LIFETIME);
            Choice choice = choices.apply(winner.label());
            String outcome;
            if (choice == Choice.EXPIRE || choice == null) {
                clock.moveTo(expiresAt);
                outcome = "EXPIRED";
            } else {
                clock.advance(DECISION_DELAY);
                if (!clock.instant().isBefore(expiresAt)) {
                    outcome = "EXPIRED";
                } else {
                    outcome = choice == Choice.ACCEPT ? "ACCEPTED" : "REJECTED";
                }
            }
            attempted.add(winner.driverId());
            rounds.add(new Round(roundNumber, winner.driverId(), winner.label(), winner.score(),
                    winner.scoreDetails(), ranking, offeredAt, expiresAt, outcome, clock.instant()));
            if ("ACCEPTED".equals(outcome)) {
                return report(seed, orderId, startedAt, "ASSIGNED", null, rounds);
            }
        }
    }

    private List<RankingEntry> ranking(int radius, Set<String> attempted) {
        List<RankingEntry> ranking = REFERENCE_DRIVERS.stream()
                .filter(driver -> !attempted.contains(driver.id()))
                .filter(driver -> driver.distanceMeters() <= radius)
                .map(driver -> {
                    DispatchScoring.Result result = DispatchScoring.evaluate(new Inputs(
                            driver.etaPickupSeconds(), ETA_DROPOFF_SECONDS, PREP_REMAINING_SECONDS,
                            driver.distanceMeters(), driver.idleSeconds(), 0));
                    return new RankingEntry(driver.id(), driver.label(), result.score(), result);
                })
                .sorted(Comparator.comparingDouble(RankingEntry::score).reversed()
                        .thenComparing(Comparator.comparingDouble(
                                (RankingEntry entry) -> entry.scoreDetails().inputs().idleSeconds()).reversed())
                        .thenComparing(RankingEntry::driverId))
                .toList();
        return ranking;
    }

    private int nextRadius(int current) {
        for (int candidate : RADII_METERS) {
            if (candidate > current) {
                return candidate;
            }
        }
        return current;
    }

    private Report report(long seed, UUID orderId, Instant startedAt, String status,
            String failureReason, List<Round> rounds) {
        return new Report(seed, orderId, initialRadiusMeters, startedAt, clock.instant(),
                status, failureReason, List.copyOf(rounds));
    }
}
