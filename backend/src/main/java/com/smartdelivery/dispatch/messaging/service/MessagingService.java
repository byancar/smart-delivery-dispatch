package com.smartdelivery.dispatch.messaging.service;

import static com.smartdelivery.dispatch.messaging.model.MessagingModels.DELIVERIES;
import static com.smartdelivery.dispatch.messaging.model.MessagingModels.LOCATIONS;
import static com.smartdelivery.dispatch.messaging.model.MessagingModels.LOCATION_INDEX;
import static com.smartdelivery.dispatch.messaging.model.MessagingModels.NOTIFICATIONS;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartdelivery.dispatch.local.model.DispatchFailure;
import com.smartdelivery.dispatch.local.model.DispatchModels.Point;
import com.smartdelivery.dispatch.local.service.LocationService;
import com.smartdelivery.dispatch.messaging.model.MessagingModels.Event;
import com.smartdelivery.dispatch.messaging.model.MessagingModels.QueuedLocation;
import com.smartdelivery.dispatch.messaging.repository.MessagingRepository;
import java.time.Instant;
import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Profile("demo & messaging")
public class MessagingService {
    private static final String LOCATION_UPDATED = "DriverLocationUpdated";
    private final ObjectMapper json;
    private final BrokerPublisher broker;
    private final LocationService locations;
    private final MessagingRepository repository;

    MessagingService(ObjectMapper json, BrokerPublisher broker, LocationService locations,
                     MessagingRepository repository) {
        this.json = json;
        this.broker = broker;
        this.locations = locations;
        this.repository = repository;
    }

    public long position() {
        return repository.position();
    }

    public java.util.List<com.smartdelivery.dispatch.messaging.model.MessagingModels.Notification> after(long position) {
        return repository.after(position);
    }

    record Location(UUID sessionId, Long sequence, Instant capturedAt, Double lat, Double lon) {}

    public QueuedLocation enqueue(UUID driverId, UUID sessionId, long sequence, Instant capturedAt, Point point) {
        UUID eventId = UUID.randomUUID();
        var location = new Location(sessionId, sequence, capturedAt, point.lat(), point.lon());
        var event = new Event(eventId, LOCATION_UPDATED, 1, driverId, sequence, Instant.now(),
                UUID.randomUUID(), json.valueToTree(location));
        try {
            broker.send(LOCATIONS, driverId, json.writeValueAsString(event));
        } catch (JsonProcessingException failure) {
            throw new IllegalStateException("Cannot encode GPS", failure);
        }
        return new QueuedLocation(eventId, true);
    }

    @KafkaListener(topics = LOCATIONS, groupId = LOCATION_INDEX)
    public void handleLocation(org.apache.kafka.clients.consumer.ConsumerRecord<String, String> record) {
        var event = decode(record);
        try {
            var update = json.treeToValue(event.payload(), Location.class);
            if (!LOCATION_UPDATED.equals(event.type()) || update.sessionId() == null || update.sequence() == null
                    || update.sequence() < 0 || !event.aggregateVersion().equals(update.sequence())
                    || update.capturedAt() == null || update.lat() == null || update.lon() == null
                    || !Double.isFinite(update.lat()) || Math.abs(update.lat()) > 85.05112878
                    || !Double.isFinite(update.lon()) || Math.abs(update.lon()) > 180) {
                throw new IllegalArgumentException("Invalid GPS payload");
            }
            locations.ingest(event.aggregateId(), update.sessionId(), update.sequence(), update.capturedAt(),
                    new Point(update.lat(), update.lon()));
        } catch (JsonProcessingException failure) {
            throw new IllegalArgumentException("Invalid GPS payload", failure);
        } catch (DispatchFailure failure) {
            if (failure.kind() != DispatchFailure.Kind.MISSING) {
                throw failure;
            }
        }
    }

    @KafkaListener(topics = DELIVERIES, groupId = NOTIFICATIONS)
    @Transactional
    public void handleDelivery(org.apache.kafka.clients.consumer.ConsumerRecord<String, String> record) {
        Event event = decode(record);
        if (event.aggregateVersion() < 1 || !(event.type().startsWith("Offer") || event.type().startsWith("Delivery"))) {
            throw new IllegalArgumentException("Invalid delivery event");
        }
        repository.notifyOnce(NOTIFICATIONS, event);
    }

    private Event decode(org.apache.kafka.clients.consumer.ConsumerRecord<String, String> record) {
        try {
            Event event = json.readValue(record.value(), Event.class);
            if (event == null || event.eventId() == null || event.schemaVersion() != 1
                    || event.aggregateId() == null || !event.aggregateId().toString().equals(record.key())
                    || event.aggregateVersion() == null || event.type() == null || event.occurredAt() == null
                    || event.traceId() == null || event.payload() == null || !event.payload().isObject()) {
                throw new IllegalArgumentException("Invalid event envelope");
            }
            return event;
        } catch (JsonProcessingException failure) {
            throw new IllegalArgumentException("Invalid event envelope", failure);
        }
    }
}
