package com.smartdelivery.dispatch.messaging.service;

import static com.smartdelivery.dispatch.messaging.model.MessagingModels.DELIVERIES;
import static com.smartdelivery.dispatch.messaging.model.MessagingModels.LOCATIONS;

import java.util.concurrent.ThreadLocalRandom;
import org.apache.kafka.common.TopicPartition;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.KafkaAdmin;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.util.backoff.BackOffExecution;

@Configuration
@Profile("demo & messaging")
class MessagingConfiguration {
    @Bean
    KafkaAdmin.NewTopics dispatchTopics() {
        return new KafkaAdmin.NewTopics(
                TopicBuilder.name(DELIVERIES).partitions(3).replicas(1).build(),
                TopicBuilder.name(LOCATIONS).partitions(3).replicas(1).build(),
                TopicBuilder.name(DELIVERIES + ".DLT").partitions(3).replicas(1).build(),
                TopicBuilder.name(LOCATIONS + ".DLT").partitions(3).replicas(1).build());
    }

    @Bean
    DefaultErrorHandler messagingErrors(KafkaTemplate<String, String> kafka) {
        var recoverer = new DeadLetterPublishingRecoverer(kafka,
                (record, failure) -> new TopicPartition(record.topic() + ".DLT", record.partition()));
        recoverer.setFailIfSendResultIsError(true);
        var handler = new DefaultErrorHandler(recoverer, () -> new BackOffExecution() {
            private int attempts;

            @Override
            public long nextBackOff() {
                if (attempts == 4) {
                    return STOP;
                }
                long ceiling = 500L << attempts++;
                return ThreadLocalRandom.current().nextLong(ceiling / 2, ceiling + 1);
            }
        });
        handler.addNotRetryableExceptions(IllegalArgumentException.class);
        return handler;
    }

    @Bean
    ThreadPoolTaskScheduler outboxScheduler() {
        return scheduler("outbox-");
    }

    @Bean
    ThreadPoolTaskScheduler taskScheduler() {
        return scheduler("dispatch-");
    }

    @Bean
    ThreadPoolTaskScheduler notificationScheduler() {
        var scheduler = scheduler("notifications-");
        scheduler.setPoolSize(4);
        return scheduler;
    }

    private ThreadPoolTaskScheduler scheduler(String prefix) {
        var scheduler = new ThreadPoolTaskScheduler();
        scheduler.setThreadNamePrefix(prefix);
        return scheduler;
    }
}
