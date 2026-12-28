package com.smartdelivery.dispatch.local.service;

import java.util.Arrays;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/** Validated local-dispatch settings shared by the API, worker and selector. */
@Component
@Profile("demo")
public class DispatchSettings {
    private final int offerSeconds;
    private final int parallelOffers;
    private final int retrySeconds;
    private final int searchWindowSeconds;
    private final int initialRadiusM;
    private final int maxCandidates;
    private final List<Integer> radiiMeters;

    public DispatchSettings(
            @Value("${dispatch.demo.offer-seconds}") int offerSeconds,
            @Value("${dispatch.demo.parallel-offers}") int parallelOffers,
            @Value("${dispatch.demo.retry-seconds}") int retrySeconds,
            @Value("${dispatch.demo.search-window-seconds}") int searchWindowSeconds,
            @Value("${dispatch.location.initial-radius-m}") int initialRadiusM,
            @Value("${dispatch.location.max-candidates}") int maxCandidates,
            @Value("${dispatch.location.radii-m}") String radii) {
        if (offerSeconds < 1 || offerSeconds > 300) {
            throw new IllegalArgumentException("Demo offer duration must be between 1 and 300 seconds");
        }
        if (parallelOffers < 1 || parallelOffers > 3) {
            throw new IllegalArgumentException("Demo parallel offers must be between 1 and 3");
        }
        if (retrySeconds < 1 || retrySeconds > 300) {
            throw new IllegalArgumentException("Demo retry interval must be between 1 and 300 seconds");
        }
        if (searchWindowSeconds < 1 || searchWindowSeconds > 3600) {
            throw new IllegalArgumentException("Demo search window must be between 1 and 3600 seconds");
        }
        if (maxCandidates < 1 || maxCandidates > 1000) {
            throw new IllegalArgumentException("Demo candidate limit must be between 1 and 1000");
        }
        List<Integer> parsed = Arrays.stream(radii.split(","))
                .map(String::trim)
                .map(Integer::valueOf)
                .toList();
        if (parsed.isEmpty() || parsed.stream().anyMatch(value -> value <= 0)
                || parsed.stream().distinct().count() != parsed.size()) {
            throw new IllegalArgumentException("Search radii must be distinct positive integers in ascending order");
        }
        for (int index = 1; index < parsed.size(); index++) {
            if (parsed.get(index) <= parsed.get(index - 1)) {
                throw new IllegalArgumentException("Search radii must be distinct positive integers in ascending order");
            }
        }
        if (!parsed.contains(initialRadiusM)) {
            throw new IllegalArgumentException("Demo initial radius must be one of the configured search radii");
        }
        this.offerSeconds = offerSeconds;
        this.parallelOffers = parallelOffers;
        this.retrySeconds = retrySeconds;
        this.searchWindowSeconds = searchWindowSeconds;
        this.initialRadiusM = initialRadiusM;
        this.maxCandidates = maxCandidates;
        this.radiiMeters = List.copyOf(parsed);
    }

    public int offerSeconds() { return offerSeconds; }
    public int parallelOffers() { return parallelOffers; }
    public int retrySeconds() { return retrySeconds; }
    public int searchWindowSeconds() { return searchWindowSeconds; }
    public int initialRadiusM() { return initialRadiusM; }
    public int maxCandidates() { return maxCandidates; }
    public List<Integer> radiiMeters() { return radiiMeters; }
}
