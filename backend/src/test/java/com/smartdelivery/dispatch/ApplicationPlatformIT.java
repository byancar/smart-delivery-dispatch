package com.smartdelivery.dispatch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * Verifies the application foundation against an isolated PostgreSQL instance.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@Testcontainers
class ApplicationPlatformIT {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer<?> POSTGRES =
            new PostgreSQLContainer<>("postgres:17.6-alpine3.22");

    @Autowired
    private TestRestTemplate rest;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void healthEndpointReportsApplicationAndDatabaseUp() throws IOException {
        ResponseEntity<String> response = rest.getForEntity("/actuator/health", String.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode body = objectMapper.readTree(response.getBody());
        assertThat(body.path("status").asText()).isEqualTo("UP");
        assertThat(body.path("components").path("db").path("status").asText()).isEqualTo("UP");
    }

    @Test
    void flywayMigrationCreatesSchemaAndRequiredIndexes() {
        List<String> tables = jdbc.queryForList(
                "SELECT tablename FROM pg_tables WHERE schemaname = 'public'", String.class);
        List<String> indexes = jdbc.queryForList(
                "SELECT indexname FROM pg_indexes WHERE schemaname = 'public'", String.class);

        assertThat(tables).contains(
                "drivers",
                "deliveries",
                "offers",
                "delivery_history",
                "idempotency_keys",
                "outbox",
                "processed_events",
                "dispatch_attempts",
                "dispatch_candidates");
        assertThat(indexes).contains(
                "uq_driver_active_delivery",
                "uq_accepted_offer_per_round",
                "idx_deliveries_dispatch_due",
                "idx_deliveries_searching_deadline",
                "idx_offers_pending_expires_at",
                "idx_outbox_unpublished_due",
                "idx_dispatch_attempts_delivery",
                "idx_dispatch_candidates_attempt");
    }

    @Test
    void databaseRejectsActiveDeliveryWithoutDriverAndSecondActiveDeliveryForSameDriver() {
        UUID driverId = insertDriver();

        assertThatThrownBy(() -> insertDelivery("ASSIGNED", null))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_deliveries_active_driver");

        insertDelivery("ASSIGNED", driverId);

        assertThatThrownBy(() -> insertDelivery("PICKED_UP", driverId))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("uq_driver_active_delivery");
    }

    @Test
    void databaseRejectsTwoAcceptedOffersForTheSameDeliveryRound() {
        UUID winner = insertDriver();
        UUID loser = insertDriver();
        UUID deliveryId = insertDelivery("ASSIGNED", winner);

        insertOffer(deliveryId, winner, 1, "ACCEPTED");

        assertThatThrownBy(() -> insertOffer(deliveryId, loser, 1, "ACCEPTED"))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("uq_accepted_offer_per_round");
    }

    private UUID insertDriver() {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO drivers (id, vehicle) VALUES (?, ?)", id, "MOTORCYCLE");
        return id;
    }

    private UUID insertDelivery(String status, UUID driverId) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                """
                INSERT INTO deliveries (
                    id, order_id, driver_id, status,
                    pickup_lat, pickup_lon, dropoff_lat, dropoff_lon,
                    ready_at, round, search_deadline_at, search_radius_m
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, CURRENT_TIMESTAMP + INTERVAL '120 seconds', 1000)
                """,
                id,
                UUID.randomUUID(),
                driverId,
                status,
                -23.5505,
                -46.6333,
                -23.5614,
                -46.6559,
                OffsetDateTime.now(ZoneOffset.UTC).plusMinutes(5),
                1);
        return id;
    }

    private UUID insertOffer(UUID deliveryId, UUID driverId, int round, String status) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                """
                INSERT INTO offers (
                    id, delivery_id, driver_id, round, status,
                    expires_at, score, score_details
                ) VALUES (?, ?, ?, ?, ?, CURRENT_TIMESTAMP + INTERVAL '20 seconds', ?, '{}'::jsonb)
                """,
                id,
                deliveryId,
                driverId,
                round,
                status,
                0.5);
        return id;
    }
}
