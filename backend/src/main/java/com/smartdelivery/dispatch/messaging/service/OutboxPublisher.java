package com.smartdelivery.dispatch.messaging.service;

import static com.smartdelivery.dispatch.messaging.model.MessagingModels.DELIVERIES;

import com.smartdelivery.dispatch.messaging.repository.MessagingRepository;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.concurrent.ThreadLocalRandom;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Profile("demo & messaging")
public class OutboxPublisher {
    private static final Logger LOGGER = LoggerFactory.getLogger(OutboxPublisher.class);
    private final MessagingRepository repository;
    private final BrokerPublisher broker;

    OutboxPublisher(MessagingRepository repository, BrokerPublisher broker, MeterRegistry metrics) {
        this.repository = repository;
        this.broker = broker;
        Gauge.builder("dispatch.outbox.pending", repository, MessagingRepository::pendingCount).register(metrics);
        Gauge.builder("dispatch.outbox.oldest.seconds", repository, MessagingRepository::oldestSeconds).register(metrics);
    }

    @Transactional
    public boolean publishNext() {
        var claimed = repository.claim();
        if (claimed.isEmpty()) {
            return false;
        }
        var event = claimed.get();
        try {
            broker.send(DELIVERIES, event.aggregateId(), event.body());
        } catch (BrokerUnavailable failure) {
            long ceiling = Math.min(30_000, 1_000L << Math.min(5, event.attempts()));
            repository.retry(event.eventId(), ThreadLocalRandom.current().nextLong(ceiling / 2, ceiling + 1));
            LOGGER.warn("Outbox event {} is pending retry", event.eventId());
            return false;
        }
        repository.published(event.eventId());
        return true;
    }
}
