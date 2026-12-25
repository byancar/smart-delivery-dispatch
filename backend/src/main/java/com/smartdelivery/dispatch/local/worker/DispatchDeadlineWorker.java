package com.smartdelivery.dispatch.local.worker;

import com.smartdelivery.dispatch.local.service.DispatchRounds;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@EnableScheduling
@Profile("demo")
class DispatchDeadlineWorker {
    private final DispatchRounds rounds;

    DispatchDeadlineWorker(DispatchRounds rounds) {
        this.rounds = rounds;
    }

    @Scheduled(fixedDelayString = "${dispatch.demo.poll-ms}")
    void dispatchDueDeliveries() {
        rounds.dispatchDueDeliveries();
    }
}
