package com.smartdelivery.dispatch.local.model;

import java.util.ArrayList;
import java.util.List;

/**
 * Pure, reproducible score function. All intermediate arithmetic uses double
 * precision; callers must not round values before comparing candidates.
 */
public final class DispatchScoring {
    public static final String WEIGHTS_VERSION = "score-v1";
    public static final Weights WEIGHTS = new Weights(0.40, 0.25, 0.15, 0.15, 0.05);

    private DispatchScoring() {}

    public record Weights(double totalTime, double synchrony, double emptyDistance, double idle, double route) {}

    public record Inputs(
            double etaPickupSeconds,
            double etaDropoffSeconds,
            double prepRemainingSeconds,
            double distanceToPickupMeters,
            double idleSeconds,
            double additionalDetourMeters) {}

    public record Component(
            String term,
            double rawValue,
            String unit,
            double normalized,
            double weight,
            double contribution) {}

    public record Result(
            String weightsVersion,
            double score,
            Inputs inputs,
            List<Component> components) {}

    public static Result evaluate(Inputs input) {
        requireFiniteNonNegative("etaPickupSeconds", input.etaPickupSeconds());
        requireFiniteNonNegative("etaDropoffSeconds", input.etaDropoffSeconds());
        requireFiniteNonNegative("distanceToPickupMeters", input.distanceToPickupMeters());
        requireFiniteNonNegative("idleSeconds", input.idleSeconds());
        requireFiniteNonNegative("additionalDetourMeters", input.additionalDetourMeters());
        if (!Double.isFinite(input.prepRemainingSeconds())) {
            throw new IllegalArgumentException("prepRemainingSeconds must be finite");
        }

        double prep = Math.max(0, input.prepRemainingSeconds());
        double totalRaw = Math.max(input.etaPickupSeconds(), prep) + input.etaDropoffSeconds();
        double synchronyRaw = Math.abs(input.etaPickupSeconds() - prep);
        List<Component> components = new ArrayList<>(5);

        double total = 1 - clamp(totalRaw / 3600);
        components.add(component("totalTime", totalRaw, "seconds", total, WEIGHTS.totalTime()));
        double synchrony = 1 - clamp(synchronyRaw / 900);
        components.add(component("synchrony", synchronyRaw, "seconds", synchrony, WEIGHTS.synchrony()));
        double emptyDistance = 1 - clamp(input.distanceToPickupMeters() / 8000);
        components.add(component("emptyDistance", input.distanceToPickupMeters(), "meters",
                emptyDistance, WEIGHTS.emptyDistance()));
        double idle = clamp(input.idleSeconds() / 1800);
        components.add(component("idle", input.idleSeconds(), "seconds", idle, WEIGHTS.idle()));
        double route = 1 - clamp(input.additionalDetourMeters() / 3000);
        components.add(component("route", input.additionalDetourMeters(), "meters", route, WEIGHTS.route()));

        double score = components.stream().mapToDouble(Component::contribution).sum();
        return new Result(WEIGHTS_VERSION, score,
                new Inputs(input.etaPickupSeconds(), input.etaDropoffSeconds(), prep,
                        input.distanceToPickupMeters(), input.idleSeconds(), input.additionalDetourMeters()),
                List.copyOf(components));
    }

    private static Component component(String term, double raw, String unit, double normalized, double weight) {
        return new Component(term, raw, unit, normalized, weight, normalized * weight);
    }

    private static double clamp(double value) {
        return Math.max(0, Math.min(1, value));
    }

    private static void requireFiniteNonNegative(String name, double value) {
        if (!Double.isFinite(value) || value < 0) {
            throw new IllegalArgumentException(name + " must be finite and non-negative");
        }
    }
}
