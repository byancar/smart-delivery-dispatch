package com.smartdelivery.dispatch.simulator.controller;

import com.smartdelivery.dispatch.local.model.DispatchScoring;
import com.smartdelivery.dispatch.simulator.model.SimulationClock;
import com.smartdelivery.dispatch.simulator.model.SimulationModels.Choice;
import com.smartdelivery.dispatch.simulator.model.SimulationModels.RankingEntry;
import com.smartdelivery.dispatch.simulator.model.SimulationModels.Report;
import com.smartdelivery.dispatch.simulator.model.SimulationModels.Round;
import com.smartdelivery.dispatch.simulator.service.DispatchSimulator;
import java.time.Instant;
import java.util.Map;

/** Standalone, seeded reference-scenario runner. It does not require Spring or Docker. */
public final class SimulationCli {
    private SimulationCli() {}

    public static void main(String[] args) {
        long seed = 42;
        int initialRadius = 2000;
        for (int index = 0; index < args.length; index++) {
            switch (args[index]) {
                case "--seed" -> seed = Long.parseLong(requireValue(args, ++index, "--seed"));
                case "--initial-radius" -> initialRadius = Integer.parseInt(
                        requireValue(args, ++index, "--initial-radius"));
                default -> throw new IllegalArgumentException("Unknown argument: " + args[index]);
            }
        }
        SimulationClock clock = new SimulationClock(Instant.parse("2026-12-28T12:00:00Z"));
        Report report = new DispatchSimulator(clock, initialRadius).runReferenceScenario(seed,
                Map.of("C", Choice.REJECT, "B", Choice.REJECT, "A", Choice.ACCEPT)::get);
        print(report);
    }

    private static String requireValue(String[] args, int index, String option) {
        if (index >= args.length) {
            throw new IllegalArgumentException(option + " needs a value");
        }
        return args[index];
    }

    private static void print(Report report) {
        System.out.printf("seed=%d orderId=%s initialRadius=%dm startedAt=%s endedAt=%s%n",
                report.seed(), report.orderId(), report.initialRadiusMeters(),
                report.startedAt(), report.endedAt());
        for (Round round : report.rounds()) {
            System.out.printf("round=%d driver=%s score=%.6f offeredAt=%s expiresAt=%s outcome=%s%n",
                    round.round(), round.label(), round.score(), round.offeredAt(), round.expiresAt(),
                    round.outcome());
            for (RankingEntry candidate : round.ranking()) {
                System.out.printf("  rank driver=%s score=%.6f terms=%s%n", candidate.label(),
                        candidate.score(), components(candidate.scoreDetails()));
            }
        }
        System.out.printf("finalStatus=%s failureReason=%s%n", report.finalStatus(), report.failureReason());
    }

    private static String components(DispatchScoring.Result result) {
        StringBuilder text = new StringBuilder();
        for (DispatchScoring.Component component : result.components()) {
            if (!text.isEmpty()) {
                text.append(", ");
            }
            text.append(component.term()).append('=').append(String.format("%.6f", component.contribution()));
        }
        return text.toString();
    }
}
