package com.smartdelivery.dispatch.messaging.worker;

import com.smartdelivery.dispatch.messaging.service.OutboxPublisher;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@Profile("demo & messaging")
@ConditionalOnProperty(name = "dispatch.messaging.outbox.enabled", matchIfMissing = true)
class OutboxWorker {
    private final OutboxPublisher publisher;

    OutboxWorker(OutboxPublisher publisher) {
        this.publisher = publisher;
    }

    @Scheduled(fixedDelayString = "${dispatch.messaging.outbox.poll-ms:250}", scheduler = "outboxScheduler")
    void publishDue() {
        for (int i = 0; i < 20 && publisher.publishNext(); i++) {
            // Each publication has its own short transaction.
        }
    }
}
