package com.smartdelivery.dispatch.simulator;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import com.smartdelivery.dispatch.simulator.model.SimulationClock;
import com.smartdelivery.dispatch.simulator.model.SimulationModels.Choice;
import com.smartdelivery.dispatch.simulator.model.SimulationModels.RankingEntry;
import com.smartdelivery.dispatch.simulator.model.SimulationModels.Report;
import com.smartdelivery.dispatch.simulator.model.SimulationModels.Round;
import com.smartdelivery.dispatch.simulator.service.DispatchSimulator;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class DispatchSimulatorTest {
    private static final Instant START = Instant.parse("2026-12-28T12:00:00Z");

    @Test
    void referenceScenarioOffersCThenBThenAWithSuccessiveRejections() {
        SimulationClock clock = new SimulationClock(START);
        Report report = new DispatchSimulator(clock, 2000).runReferenceScenario(42, choices(
                Map.of("C", Choice.REJECT, "B", Choice.REJECT, "A", Choice.ACCEPT)));

        assertThat(report.finalStatus()).isEqualTo("ASSIGNED");
        assertThat(report.rounds()).extracting(Round::label).containsExactly("C", "B", "A");
        assertThat(report.rounds()).extracting(Round::outcome).containsExactly("REJECTED", "REJECTED", "ACCEPTED");
        assertThat(report.rounds().getFirst().ranking()).extracting(RankingEntry::label)
                .containsExactly("C", "B", "A");
        assertThat(report.rounds().getFirst().ranking().get(0).score())
                .isCloseTo(0.7941666666666666, within(1e-12));
        assertThat(report.rounds().getFirst().ranking().get(1).score())
                .isCloseTo(0.7183333333333333, within(1e-12));
        assertThat(report.rounds().getFirst().ranking().get(2).score())
                .isCloseTo(0.6510416666666667, within(1e-12));
        assertThat(report.rounds().get(0).offeredAt()).isEqualTo(START);
        assertThat(report.rounds().get(1).offeredAt()).isEqualTo(START.plusSeconds(5));
        assertThat(report.rounds().get(2).offeredAt()).isEqualTo(START.plusSeconds(10));
        assertThat(report.endedAt()).isEqualTo(START.plusSeconds(15));
        assertThat(report.rounds().get(2).score()).isCloseTo(0.6510416666666667, within(1e-12));
        assertThat(report.startedAt()).isEqualTo(START);
        assertThat(clock.instant()).isEqualTo(report.endedAt());
    }

    @Test
    void sameSeedIsReproducibleAndDifferentSeedsChangeStableIdentifiers() {
        var first = run(7, 2000, Map.of("A", Choice.ACCEPT));
        var same = run(7, 2000, Map.of("A", Choice.ACCEPT));
        var other = run(8, 2000, Map.of("A", Choice.ACCEPT));

        assertThat(first).isEqualTo(same);
        assertThat(first.orderId()).isNotEqualTo(other.orderId());
        assertThat(first.seed()).isEqualTo(7);
    }

    @Test
    void controlledClockExpiresAnOfferAndNeverOffersThatDriverAgain() {
        SimulationClock clock = new SimulationClock(START);
        Report report = new DispatchSimulator(clock, 2000).runReferenceScenario(42,
                choices(Map.of("C", Choice.EXPIRE, "B", Choice.REJECT, "A", Choice.ACCEPT)));

        Round expired = report.rounds().getFirst();
        assertThat(expired.label()).isEqualTo("C");
        assertThat(expired.outcome()).isEqualTo("EXPIRED");
        assertThat(expired.resolvedAt()).isEqualTo(START.plusSeconds(20));
        assertThat(report.rounds().get(1).label()).isEqualTo("B");
        assertThat(report.rounds().get(1).offeredAt()).isEqualTo(START.plusSeconds(20));
        assertThat(report.rounds().get(1).outcome()).isEqualTo("REJECTED");
        assertThat(report.rounds().get(1).ranking()).extracting(RankingEntry::label)
                .containsExactly("B", "A");
        assertThat(report.rounds().get(2).label()).isEqualTo("A");
        assertThat(report.rounds().get(2).offeredAt()).isEqualTo(START.plusSeconds(25));
        assertThat(report.endedAt()).isEqualTo(START.plusSeconds(30));
        assertThat(report.finalStatus()).isEqualTo("ASSIGNED");
    }

    @Test
    void oneKilometreStartExcludesCUntilTheRadiusExpands() {
        Report report = new DispatchSimulator(new SimulationClock(START), 1000).runReferenceScenario(42,
                choices(Map.of("A", Choice.REJECT, "B", Choice.REJECT, "C", Choice.ACCEPT)));

        assertThat(report.rounds()).extracting(Round::label).containsExactly("B", "A", "C");
        assertThat(report.rounds().getFirst().ranking()).extracting(RankingEntry::label)
                .containsExactly("B", "A");
        assertThat(report.rounds().get(2).offeredAt()).isEqualTo(START.plusSeconds(10));
    }

    @Test
    void exhaustedScenarioFailsOnlyWhenTheSearchWindowEnds() {
        Report report = new DispatchSimulator(new SimulationClock(START), 2000).runReferenceScenario(42,
                choices(Map.of("A", Choice.REJECT, "B", Choice.REJECT, "C", Choice.REJECT)));

        assertThat(report.finalStatus()).isEqualTo("FAILED");
        assertThat(report.failureReason()).isEqualTo("SEARCH_WINDOW_EXHAUSTED");
        assertThat(report.rounds()).hasSize(3);
        assertThat(report.endedAt()).isEqualTo(START.plus(DispatchSimulator.SEARCH_WINDOW));
        assertThat(report.endedAt()).isEqualTo(START.plus(Duration.ofSeconds(120)));
        assertThat(report.rounds()).extracting(Round::outcome).containsOnly("REJECTED");
    }

    private Report run(long seed, int radius, Map<String, Choice> choices) {
        return new DispatchSimulator(new SimulationClock(START), radius).runReferenceScenario(seed, choices(choices));
    }

    private static java.util.function.Function<String, Choice> choices(Map<String, Choice> choices) {
        return choices::get;
    }
}
