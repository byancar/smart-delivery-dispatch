package com.smartdelivery.dispatch.local.model;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

import com.smartdelivery.dispatch.local.model.DispatchScoring.Inputs;
import java.util.Map;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

class DispatchScoringTest {
    @Test
    void referenceScenarioRanksCThenBThenAWithExactWeights() {
        var a = score(300, 480, 120);
        var b = score(800, 180, 600);
        var c = score(1200, 300, 1200);

        assertThat(a.score()).isCloseTo(0.6510416666666667, within(1e-12));
        assertThat(b.score()).isCloseTo(0.7183333333333333, within(1e-12));
        assertThat(c.score()).isCloseTo(0.7941666666666666, within(1e-12));
        assertThat(c.score()).isGreaterThan(b.score());
        assertThat(b.score()).isGreaterThan(a.score());
    }

    @Test
    void explanationContainsFiveContributionsThatSumToTheScore() {
        DispatchScoring.Result result = score(1200, 300, 1200);

        assertThat(result.weightsVersion()).isEqualTo("score-v1");
        assertThat(result.components()).extracting(DispatchScoring.Component::term)
                .containsExactly("totalTime", "synchrony", "emptyDistance", "idle", "route");
        Map<String, DispatchScoring.Component> byTerm = result.components().stream()
                .collect(Collectors.toMap(DispatchScoring.Component::term, value -> value));
        assertThat(byTerm.get("synchrony").normalized()).isEqualTo(1.0);
        assertThat(byTerm.get("synchrony").contribution()).isCloseTo(0.25, within(1e-12));
        assertThat(byTerm.get("idle").contribution()).isCloseTo(2.0 / 3 * 0.15, within(1e-12));
        assertThat(result.components()).extracting(DispatchScoring.Component::weight)
                .containsExactly(0.40, 0.25, 0.15, 0.15, 0.05);
        double contributions = result.components().stream().mapToDouble(DispatchScoring.Component::contribution).sum();
        assertThat(contributions).isCloseTo(result.score(), within(1e-15));
    }

    @Test
    void normalizesPreparationToZeroAndClampsEveryTerm() {
        var late = DispatchScoring.evaluate(new Inputs(100_000, 100_000, -50, 50_000, 50_000, 50_000));
        assertThat(late.inputs().prepRemainingSeconds()).isZero();
        assertThat(late.components()).allSatisfy(component -> {
            assertThat(component.normalized()).isBetween(0.0, 1.0);
            assertThat(component.contribution()).isBetween(0.0, component.weight());
        });
        assertThat(late.components().stream()
                .filter(component -> component.term().equals("idle"))
                .findFirst().orElseThrow().normalized()).isEqualTo(1.0);
        assertThat(late.score()).isEqualTo(0.15);
    }

    @Test
    void rejectsInvalidInputsInsteadOfReturningANonFiniteScore() {
        assertThatThrownBy(() -> DispatchScoring.evaluate(new Inputs(-1, 900, 300, 300, 120, 0)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> DispatchScoring.evaluate(new Inputs(Double.NaN, 900, 300, 300, 120, 0)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> DispatchScoring.evaluate(new Inputs(1, 900, 300, 300, Double.POSITIVE_INFINITY, 0)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private DispatchScoring.Result score(double distance, double etaPickup, double idle) {
        return DispatchScoring.evaluate(new Inputs(etaPickup, 900, 300, distance, idle, 0));
    }
}
