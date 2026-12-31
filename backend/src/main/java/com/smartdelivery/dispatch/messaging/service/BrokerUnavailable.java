package com.smartdelivery.dispatch.messaging.service;

public class BrokerUnavailable extends RuntimeException {
    public BrokerUnavailable(Throwable cause) {
        super("Kafka did not acknowledge the event", cause);
    }
}
