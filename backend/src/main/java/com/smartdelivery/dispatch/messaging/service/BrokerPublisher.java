package com.smartdelivery.dispatch.messaging.service;

import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.springframework.context.annotation.Profile;
import org.springframework.kafka.KafkaException;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;

@Component
@Profile("demo & messaging")
class BrokerPublisher {
    private final KafkaTemplate<String, String> kafka;

    BrokerPublisher(KafkaTemplate<String, String> kafka) {
        this.kafka = kafka;
    }

    void send(String topic, UUID key, String envelope) {
        try {
            kafka.send(topic, key.toString(), envelope).get(4, TimeUnit.SECONDS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new BrokerUnavailable(interrupted);
        } catch (TimeoutException | ExecutionException | KafkaException failure) {
            throw new BrokerUnavailable(failure);
        }
    }
}
