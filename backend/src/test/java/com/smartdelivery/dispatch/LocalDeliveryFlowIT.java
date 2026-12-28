package com.smartdelivery.dispatch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.web.servlet.context.ServletWebServerApplicationContext;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@Testcontainers
class LocalDeliveryFlowIT {
    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17.6-alpine3.22");
    @Container
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7.4.12-alpine").withExposedPorts(6379);
    private final TestRestTemplate http = new TestRestTemplate();

    @Test
    void completesAndReplaysAfterRestartWithoutDuplicatingEffects() {
        String operator = token();
        String primary = token();
        String secondary = token();
        UUID order = UUID.randomUUID();
        String delivery;
        String completeKey = token();
        JsonNode result;
        try (var app = start(operator)) {
            reset(app);
            assertThat(call(app, null, HttpMethod.GET, "/drivers/me/offers", null, null).getStatusCode())
                    .isEqualTo(HttpStatus.UNAUTHORIZED);
            register(app, operator, primary);
            register(app, operator, secondary);
            assertThat(call(app, primary, HttpMethod.POST, "/drivers", token(),
                    Map.of("vehicle", "CAR", "token", token())).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
            String availabilityKey = token();
            JsonNode session = expect(call(app, primary, HttpMethod.PUT, "/drivers/me/availability", availabilityKey,
                    Map.of("online", true)), HttpStatus.OK);
            assertThat(session.path("sessionId").isTextual()).isTrue();
            sendLocation(app, primary, session);
            assertThat(expect(call(app, primary, HttpMethod.PUT, "/drivers/me/availability", availabilityKey,
                    Map.of("online", true)), HttpStatus.OK)).isEqualTo(session);
            delivery = create(app, operator, order, "MOTORCYCLE");
            assertThat(create(app, operator, order, "MOTORCYCLE")).isEqualTo(delivery);

            String offer = waitForOffer(app, primary, delivery);
            assertThat(call(app, secondary, HttpMethod.POST, "/offers/" + offer + "/accept", token(), null)
                    .getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
            assertThat(expect(call(app, secondary, HttpMethod.GET, "/drivers/me/offers", null, null),
                    HttpStatus.OK).isEmpty()).isTrue();
            expect(call(app, primary, HttpMethod.POST, "/offers/" + offer + "/accept", token(), null), HttpStatus.OK);
            expect(call(app, primary, HttpMethod.POST, "/deliveries/" + delivery + "/pickup", token(), null), HttpStatus.OK);
            assertThat(call(app, operator, HttpMethod.POST, "/deliveries/" + delivery + "/cancel", token(), null)
                    .getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
            result = expect(call(app, primary, HttpMethod.POST, "/deliveries/" + delivery + "/complete", completeKey,
                    null), HttpStatus.OK);
            assertThat(result.path("status").asText()).isEqualTo("DELIVERED");
        }
        try (var app = start(operator)) {
            String path = "/deliveries/" + delivery;
            JsonNode snapshot = expect(call(app, operator, HttpMethod.GET, path, null, null), HttpStatus.OK);
            assertThat(snapshot.path("delivery").path("status").asText()).isEqualTo("DELIVERED");
            assertThat(snapshot.path("history")).extracting(entry -> entry.path("reason").asText())
                    .containsExactly("CREATED", "OFFER_ACCEPTED", "PICKUP", "MANUAL_SUPPORT_REQUESTED", "COMPLETE");
            assertThat(expect(call(app, primary, HttpMethod.POST, path + "/complete", completeKey, null),
                    HttpStatus.OK)).isEqualTo(result);
            assertThat(call(app, primary, HttpMethod.POST, "/deliveries/" + UUID.randomUUID() + "/complete",
                    completeKey, null).getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
            JdbcTemplate db = app.getBean(JdbcTemplate.class);
            assertThat(db.queryForObject("SELECT count(*) FROM outbox WHERE aggregate_id = ? AND type = 'DeliveryCompleted'",
                    Long.class, UUID.fromString(delivery))).isEqualTo(1);
            assertThat(db.queryForObject("SELECT count(*) FROM delivery_history WHERE delivery_id = ? AND to_status = 'DELIVERED'",
                    Long.class, UUID.fromString(delivery))).isEqualTo(1);
            assertThat(waitForOffer(app, primary, create(app, operator, UUID.randomUUID(), "MOTORCYCLE"))).isNotBlank();
        }
    }

    @Test
    void handlesRejectionWithdrawalAndCancellation() {
        String operator = token();
        String first = token();
        String second = token();
        try (var app = start(operator)) {
            reset(app);
            register(app, operator, first);
            register(app, operator, second);
            String delivery = create(app, operator, UUID.randomUUID(), "MOTORCYCLE");
            online(app, first);
            String rejected = waitForOffer(app, first, delivery);
            assertThat(expect(call(app, first, HttpMethod.POST, "/offers/" + rejected + "/reject", token(), null),
                    HttpStatus.OK).path("status").asText()).isEqualTo("REJECTED");
            online(app, second);
            String accepted = waitForOffer(app, second, delivery);
            expect(call(app, second, HttpMethod.POST, "/offers/" + accepted + "/accept", token(), null), HttpStatus.OK);
            String path = "/deliveries/" + delivery;
            JsonNode withdrawn = expect(call(app, second, HttpMethod.POST, path + "/withdraw", token(), null), HttpStatus.OK);
            assertThat(withdrawn.path("status").asText()).isEqualTo("SEARCHING");
            assertThat(withdrawn.path("driverId").isNull()).isTrue();
            assertThat(expect(call(app, operator, HttpMethod.POST, path + "/cancel", token(), null),
                    HttpStatus.OK).path("status").asText()).isEqualTo("CANCELLED");
        }
    }

    private void reset(ServletWebServerApplicationContext app) {
        flushRedis();
        app.getBean(JdbcTemplate.class).execute(
                "TRUNCATE dispatch_candidates, dispatch_attempts, idempotency_keys, delivery_history, outbox, offers, deliveries, drivers");
    }

    private void flushRedis() {
        try {
            REDIS.execInContainer("redis-cli", "FLUSHALL");
        } catch (Exception error) {
            throw new IllegalStateException("Could not reset Redis", error);
        }
    }

    private ServletWebServerApplicationContext start(String operator) {
        return (ServletWebServerApplicationContext) new SpringApplicationBuilder(SmartDeliveryDispatchApplication.class)
                .profiles("demo").run("--server.port=0", "--DEMO_OPERATOR_TOKEN=" + operator,
                        "--spring.datasource.url=" + POSTGRES.getJdbcUrl(),
                        "--spring.datasource.username=" + POSTGRES.getUsername(),
                        "--spring.datasource.password=" + POSTGRES.getPassword(),
                        "--spring.data.redis.host=" + REDIS.getHost(),
                        "--spring.data.redis.port=" + REDIS.getMappedPort(6379),
                        "--dispatch.demo.poll-ms=100", "--dispatch.demo.offer-seconds=45");
    }

    private void register(ServletWebServerApplicationContext app, String operator, String driver) {
        expect(call(app, operator, HttpMethod.POST, "/drivers", token(),
                Map.of("vehicle", "MOTORCYCLE", "token", driver)), HttpStatus.CREATED);
    }

    private void online(ServletWebServerApplicationContext app, String driver) {
        JsonNode session = expect(call(app, driver, HttpMethod.PUT, "/drivers/me/availability", token(),
                Map.of("online", true)), HttpStatus.OK);
        sendLocation(app, driver, session);
    }

    private void sendLocation(ServletWebServerApplicationContext app, String driver, JsonNode session) {
        JsonNode result = expect(call(app, driver, HttpMethod.PUT, "/drivers/me/location", null,
                Map.of("sessionId", session.path("sessionId").asText(), "sequence", 1,
                        "capturedAt", OffsetDateTime.now().toString(),
                        "lat", -23.5505, "lon", -46.6333)), HttpStatus.ACCEPTED);
        assertThat(result.path("applied").asBoolean()).isTrue();
    }

    private String create(ServletWebServerApplicationContext app, String operator, UUID order, String vehicle) {
        var body = Map.of("orderId", order, "pickup", Map.of("lat", -23.5505, "lon", -46.6333),
                "dropoff", Map.of("lat", -23.5614, "lon", -46.6559),
                "readyAt", OffsetDateTime.now().withNano(0).toString(), "requiredVehicle", vehicle);
        return expect(call(app, operator, HttpMethod.POST, "/deliveries", token(), body),
                HttpStatus.CREATED).path("id").asText();
    }

    private String waitForOffer(ServletWebServerApplicationContext app, String driver, String deliveryId) {
        return await().atMost(Duration.ofSeconds(10)).until(() -> {
            JsonNode offers = expect(call(app, driver, HttpMethod.GET, "/drivers/me/offers", null, null), HttpStatus.OK);
            for (JsonNode offer : offers) {
                if (deliveryId.equals(offer.path("deliveryId").asText())) {
                    return offer.path("id").asText();
                }
            }
            return "";
        }, id -> !id.isEmpty());
    }

    private ResponseEntity<JsonNode> call(ServletWebServerApplicationContext app, String bearer, HttpMethod method,
            String path, String key, Object body) {
        HttpHeaders headers = new HttpHeaders();
        if (bearer != null) {
            headers.setBearerAuth(bearer);
        }
        if (key != null) {
            headers.set("Idempotency-Key", key);
        }
        return http.exchange("http://127.0.0.1:" + app.getWebServer().getPort() + "/api/v1" + path, method,
                new HttpEntity<>(body, headers), JsonNode.class);
    }

    private JsonNode expect(ResponseEntity<JsonNode> response, HttpStatus status) {
        assertThat(response.getStatusCode()).as("response %s", response.getBody()).isEqualTo(status);
        return response.getBody();
    }

    private String token() {
        return UUID.randomUUID().toString();
    }
}
