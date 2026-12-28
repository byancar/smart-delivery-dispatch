package com.smartdelivery.dispatch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.awaitility.Awaitility.await;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.web.servlet.context.ServletWebServerApplicationContext;
import org.springframework.data.redis.core.StringRedisTemplate;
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
class LocationSelectionIT {
    private static final double PICKUP_LAT = -23.5505;
    private static final double PICKUP_LON = -46.6333;
    private static final double DROPOFF_LAT = -23.5614;
    private static final double DROPOFF_LON = -46.6559;
    private static final double METERS_PER_DEGREE_LAT = 6_371_000 * Math.PI / 180;
    private static final String CAPTURED_KEY = "dispatch:{location-sao-paulo}:captured";

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17.6-alpine3.22");
    @Container
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7.4.12-alpine").withExposedPorts(6379);

    private final TestRestTemplate http = new TestRestTemplate();
    private final String operator = token();

    @Test
    void locationRanksCThenBThenAWhenAllThreeAreInsideTwoKilometres() {
        try (var app = start("--dispatch.location.initial-radius-m=2000")) {
            reset(app);
            Driver c = onlineAt(app, "MOTORCYCLE", 1200, 1);
            Driver b = onlineAt(app, "MOTORCYCLE", 800, 2);
            Driver a = onlineAt(app, "MOTORCYCLE", 300, 3);
            UUID delivery = create(app, OffsetDateTime.now().plusMinutes(5));

            JsonNode cOffer = waitForOffer(app, c, delivery);
            JsonNode decisions = decisions(app, delivery);
            JsonNode firstAttempt = decisions.path("attempts").get(0);
            assertThat(firstAttempt.path("outcome").asText()).isEqualTo("OFFERED");
            assertThat(firstAttempt.path("radiusMeters").asInt()).isEqualTo(2000);
            Map<String, String> labels = Map.of(c.id().toString(), "C", b.id().toString(), "B", a.id().toString(), "A");
            List<String> ranked = new ArrayList<>();
            for (JsonNode candidate : firstAttempt.path("candidates")) {
                ranked.add(labels.get(candidate.path("driverId").asText()));
            }
            assertThat(ranked).containsExactly("C", "B", "A");

            JsonNode selected = firstAttempt.path("candidates").get(0);
            assertThat(selected.path("selected").asBoolean()).isTrue();
            assertThat(selected.path("reason").asText()).isEqualTo("SELECTED");
            assertThat(selected.path("score").asDouble()).isGreaterThan(firstAttempt.path("candidates").get(1).path("score").asDouble());
            assertThat(firstAttempt.path("candidates").get(1).path("reason").asText()).isEqualTo("NOT_SELECTED");
            assertThat(firstAttempt.path("candidates").get(2).path("reason").asText()).isEqualTo("NOT_SELECTED");
            assertThat(firstAttempt.path("candidates").get(0).path("distanceMeters").asDouble())
                    .isCloseTo(1200, within(5.0));
            assertThat(firstAttempt.path("candidates").get(1).path("distanceMeters").asDouble())
                    .isCloseTo(800, within(5.0));
            assertThat(firstAttempt.path("candidates").get(2).path("distanceMeters").asDouble())
                    .isCloseTo(300, within(5.0));
            assertScoreExplanation(selected);
            assertThat(decisions.path("weightsVersion").asText()).isEqualTo("score-v1");

            expect(call(app, c.credential(), HttpMethod.POST, "/api/v1/offers/" + cOffer.path("id").asText() + "/reject",
                    token(), null), HttpStatus.OK);
            JsonNode bOffer = waitForOffer(app, b, delivery);
            expect(call(app, b.credential(), HttpMethod.POST, "/api/v1/offers/" + bOffer.path("id").asText() + "/reject",
                    token(), null), HttpStatus.OK);
            JsonNode aOffer = waitForOffer(app, a, delivery);
            expect(call(app, a.credential(), HttpMethod.POST, "/api/v1/offers/" + aOffer.path("id").asText() + "/accept",
                    token(), null), HttpStatus.OK);
            assertThat(snapshot(app, delivery).path("delivery").path("driverId").asText()).isEqualTo(a.id().toString());
            expect(call(app, a.credential(), HttpMethod.POST,
                    "/api/v1/deliveries/" + delivery + "/pickup", token(), null), HttpStatus.OK);
            expect(call(app, a.credential(), HttpMethod.POST,
                    "/api/v1/deliveries/" + delivery + "/complete", token(), null), HttpStatus.OK);

            JsonNode finalDecisions = decisions(app, delivery);
            List<String> offeredTo = new ArrayList<>();
            for (JsonNode attempt : finalDecisions.path("attempts")) {
                if ("OFFERED".equals(attempt.path("outcome").asText())) {
                    for (JsonNode candidate : attempt.path("candidates")) {
                        if (candidate.path("selected").asBoolean()) {
                            offeredTo.add(labels.get(candidate.path("driverId").asText()));
                        }
                    }
                }
            }
            assertThat(offeredTo).containsExactly("C", "B", "A");
            assertThat(finalDecisions.path("status").asText()).isEqualTo("DELIVERED");
            assertThat(snapshot(app, delivery).path("history")).extracting(entry -> entry.path("reason").asText())
                    .containsExactly("CREATED", "OFFER_ACCEPTED", "PICKUP", "COMPLETE");
        }
    }

    @Test
    void locationRejectsStaleOutOfOrderAndOldSessionWithoutReplacingNewestPosition() throws Exception {
        try (var app = start("--dispatch.location.initial-radius-m=2000")) {
            reset(app);
            Driver driver = register(app, "MOTORCYCLE");
            JsonNode session = online(app, driver.credential(), true);
            UUID firstSession = UUID.fromString(session.path("sessionId").asText());
            driver = driver.withSession(firstSession);
            Instant captured = Instant.now();
            double farLat = latAtMeters(1500);
            assertThat(send(app, driver, firstSession, 12, captured, PICKUP_LAT, PICKUP_LON).path("applied").asBoolean())
                    .isTrue();

            StringRedisTemplate redis = app.getBean(StringRedisTemplate.class);
            Double scoreBefore = redis.opsForZSet().score(CAPTURED_KEY, driver.id().toString());
            long expectedMicros = captured.getEpochSecond() * 1_000_000L + captured.getNano() / 1_000L;
            assertThat(scoreBefore).isNotNull();
            assertThat(scoreBefore.longValue()).isEqualTo(expectedMicros);

            assertLocation(app, driver, firstSession, 10, captured, "OUT_OF_ORDER", farLat, PICKUP_LON);
            assertLocation(app, driver, firstSession, 12, captured.plusMillis(100), "OUT_OF_ORDER", farLat, PICKUP_LON);
            assertThat(redis.opsForZSet().score(CAPTURED_KEY, driver.id().toString())).isEqualTo(scoreBefore);
            assertLocation(app, driver, firstSession, 13, captured.minusSeconds(31), "STALE_CAPTURE", farLat, PICKUP_LON);
            assertLocation(app, driver, firstSession, 14, captured.plusSeconds(6), "FUTURE_CAPTURE", farLat, PICKUP_LON);

            UUID delivery = create(app, OffsetDateTime.now().plusMinutes(5));
            waitForOffer(app, driver, delivery);
            JsonNode attempt = decisions(app, delivery).path("attempts").get(0);
            assertThat(attempt.path("candidates").get(0).path("distanceMeters").asDouble()).isLessThan(2.0);
            assertThat(attempt.path("candidates").get(0).path("distanceMeters").asDouble())
                    .isNotCloseTo(1500.0, within(50.0));

            expect(call(app, driver.credential(), HttpMethod.PUT, "/api/v1/drivers/me/availability",
                    token(), Map.of("online", false)), HttpStatus.OK);
            JsonNode nextSession = online(app, driver.credential(), true);
            UUID secondSession = UUID.fromString(nextSession.path("sessionId").asText());
            assertThat(secondSession).isNotEqualTo(firstSession);
            Driver renewed = driver.withSession(secondSession);
            assertLocation(app, renewed, firstSession, 15, Instant.now(), "SESSION_MISMATCH", farLat, PICKUP_LON);

            JsonNode accepted = send(app, renewed, secondSession, 1, Instant.now(),
                    latAtMeters(100), PICKUP_LON);
            assertThat(accepted.path("applied").asBoolean()).isTrue();
            UUID secondDelivery = create(app, OffsetDateTime.now().plusMinutes(5));
            waitForOffer(app, renewed, secondDelivery);
            JsonNode afterSessionChange = decisions(app, secondDelivery).path("attempts").get(0)
                    .path("candidates").get(0);
            assertThat(afterSessionChange.path("distanceMeters").asDouble()).isCloseTo(100, within(3.0));
        }
    }

    @Test
    void expandsFromOneKilometreToTwoBeforeOffering() {
        try (var app = start("--dispatch.location.initial-radius-m=1000")) {
            reset(app);
            Driver driver = onlineAt(app, "BICYCLE", 1500, 1);
            UUID delivery = create(app, OffsetDateTime.now().plusMinutes(5));

            waitForOffer(app, driver, delivery);
            JsonNode decisions = decisions(app, delivery);
            assertThat(decisions.path("attempts")).hasSize(2);
            assertThat(decisions.path("attempts").get(0).path("outcome").asText()).isEqualTo("NO_CANDIDATES");
            assertThat(decisions.path("attempts").get(0).path("radiusMeters").asInt()).isEqualTo(1000);
            assertThat(decisions.path("attempts").get(1).path("outcome").asText()).isEqualTo("OFFERED");
            assertThat(decisions.path("attempts").get(1).path("radiusMeters").asInt()).isEqualTo(2000);
            assertThat(decisions.path("searchRadiusM").asInt()).isEqualTo(2000);
            assertThat(decisions.path("attempts").get(1).path("candidates").get(0).path("distanceMeters").asDouble())
                    .isCloseTo(1500, within(5.0));
        }
    }

    @Test
    void withoutGpsThereIsNoOfferAndTheBoundedSearchFailsAtItsDeadline() {
        try (var app = start("--dispatch.demo.search-window-seconds=2", "--dispatch.demo.retry-seconds=1")) {
            reset(app);
            Driver driver = register(app, "BICYCLE");
            online(app, driver.credential(), true);
            UUID delivery = create(app, OffsetDateTime.now().plusMinutes(5));

            await().atMost(Duration.ofSeconds(3)).until(() -> decisions(app, delivery).path("attempts").size() > 0);
            JsonNode beforeFailure = decisions(app, delivery);
            assertThat(beforeFailure.path("attempts")).allMatch(attempt ->
                    "NO_CANDIDATES".equals(attempt.path("outcome").asText()));
            assertThat(offers(app, driver.credential())).isEmpty();

            JsonNode failed = await().atMost(Duration.ofSeconds(8)).until(() ->
                    snapshot(app, delivery).path("delivery").path("status").asText().equals("FAILED")
                            ? snapshot(app, delivery).path("delivery") : null, value -> value != null);
            assertThat(failed.path("searchFailureReason").asText()).isEqualTo("SEARCH_WINDOW_EXHAUSTED");
            JsonNode snapshot = snapshot(app, delivery);
            assertThat(snapshot.path("history")).extracting(entry -> entry.path("reason").asText())
                    .contains("SEARCH_WINDOW_EXHAUSTED");
            assertThat(offerCount(app, delivery)).isZero();
            JdbcTemplate db = app.getBean(JdbcTemplate.class);
            assertThat(db.queryForObject("""
                    SELECT count(*) FROM outbox WHERE aggregate_id = ? AND type = 'DeliverySearchFailed'
                    """, Long.class, delivery)).isEqualTo(1);
            assertThat(decisions(app, delivery).path("attempts")).last()
                    .satisfies(attempt -> assertThat(attempt.path("outcome").asText()).isEqualTo("WINDOW_EXHAUSTED"));
        }
    }

    @Test
    void indexOutageIsAnObservableTechnicalRetryAndDoesNotAdvanceTheRadius() throws Exception {
        try (var app = start("--dispatch.location.initial-radius-m=1000", "--dispatch.demo.retry-seconds=1")) {
            reset(app);
            Driver driver = onlineAt(app, "MOTORCYCLE", 0, 1);
            REDIS.execInContainer("redis-cli", "CLIENT", "PAUSE", "3500", "ALL");
            UUID delivery = create(app, OffsetDateTime.now().plusMinutes(5));

            JsonNode duringOutage = await().atMost(Duration.ofSeconds(6)).until(() -> {
                JsonNode current = decisions(app, delivery);
                return current.path("attempts").size() > 0
                        && "INDEX_UNAVAILABLE".equals(current.path("attempts").get(0).path("outcome").asText())
                        ? current : null;
            }, value -> value != null);
            assertThat(duringOutage.path("attempts")).allMatch(attempt ->
                    "INDEX_UNAVAILABLE".equals(attempt.path("outcome").asText()));
            assertThat(duringOutage.path("attempts").get(0).path("radiusMeters").asInt()).isEqualTo(1000);
            assertThat(duringOutage.path("searchRadiusM").asInt()).isEqualTo(1000);
            assertThat(duringOutage.path("status").asText()).isEqualTo("SEARCHING");
            assertThat(offers(app, driver.credential())).isEmpty();

            waitForOffer(app, driver, delivery);
            JsonNode recovered = decisions(app, delivery);
            assertThat(recovered.path("attempts")).anyMatch(attempt ->
                    "INDEX_UNAVAILABLE".equals(attempt.path("outcome").asText()));
            assertThat(recovered.path("attempts")).anyMatch(attempt ->
                    "OFFERED".equals(attempt.path("outcome").asText()));
            assertThat(recovered.path("attempts")).allMatch(attempt ->
                    attempt.path("radiusMeters").asInt() == 1000);
        }
    }

    private void assertScoreExplanation(JsonNode candidate) {
        JsonNode details = candidate.path("scoreDetails");
        assertThat(details.path("weightsVersion").asText()).isEqualTo("score-v1");
        assertThat(details.path("components")).hasSize(5);
        double contributions = 0;
        for (JsonNode component : details.path("components")) {
            assertThat(component.path("weight").asDouble()).isGreaterThan(0);
            assertThat(component.path("normalized").asDouble()).isBetween(0.0, 1.0);
            assertThat(component.path("contribution").asDouble()).isCloseTo(
                    component.path("normalized").asDouble() * component.path("weight").asDouble(), within(1e-12));
            contributions += component.path("contribution").asDouble();
        }
        assertThat(contributions).isCloseTo(details.path("score").asDouble(), within(1e-12));
        assertThat(candidate.path("score").asDouble()).isCloseTo(details.path("score").asDouble(), within(1e-15));
    }

    private ServletWebServerApplicationContext start(String... extra) {
        String[] args = new String[9 + extra.length];
        args[0] = "--server.port=0";
        args[1] = "--DEMO_OPERATOR_TOKEN=" + operator;
        args[2] = "--spring.datasource.url=" + POSTGRES.getJdbcUrl();
        args[3] = "--spring.datasource.username=" + POSTGRES.getUsername();
        args[4] = "--spring.datasource.password=" + POSTGRES.getPassword();
        args[5] = "--spring.data.redis.host=" + REDIS.getHost();
        args[6] = "--spring.data.redis.port=" + REDIS.getMappedPort(6379);
        args[7] = "--dispatch.demo.poll-ms=100";
        args[8] = "--dispatch.demo.offer-seconds=60";
        System.arraycopy(extra, 0, args, 9, extra.length);
        return (ServletWebServerApplicationContext) new SpringApplicationBuilder(SmartDeliveryDispatchApplication.class)
                .profiles("demo").run(args);
    }

    private void reset(ServletWebServerApplicationContext app) {
        try {
            REDIS.execInContainer("redis-cli", "FLUSHALL");
        } catch (Exception error) {
            throw new IllegalStateException("Could not reset Redis", error);
        }
        app.getBean(JdbcTemplate.class).execute(
                "TRUNCATE dispatch_candidates, dispatch_attempts, idempotency_keys, delivery_history, outbox, offers, deliveries, drivers");
    }

    private Driver register(ServletWebServerApplicationContext app, String vehicle) {
        String credential = token();
        JsonNode registered = expect(call(app, operator, HttpMethod.POST, "/api/v1/drivers", token(),
                Map.of("vehicle", vehicle, "token", credential)), HttpStatus.CREATED);
        return new Driver(UUID.fromString(registered.path("id").asText()), credential, null);
    }

    private Driver onlineAt(ServletWebServerApplicationContext app, String vehicle, double meters, long sequence) {
        Driver driver = register(app, vehicle);
        JsonNode session = online(app, driver.credential(), true);
        driver = driver.withSession(UUID.fromString(session.path("sessionId").asText()));
        JsonNode stored = send(app, driver, driver.sessionId(), sequence, Instant.now(), latAtMeters(meters), PICKUP_LON);
        assertThat(stored.path("applied").asBoolean()).as("GPS for %s", vehicle).isTrue();
        return driver;
    }

    private JsonNode online(ServletWebServerApplicationContext app, String credential, boolean online) {
        return expect(call(app, credential, HttpMethod.PUT, "/api/v1/drivers/me/availability", token(),
                Map.of("online", online)), HttpStatus.OK);
    }

    private JsonNode send(ServletWebServerApplicationContext app, Driver driver, UUID session, long sequence,
            Instant capturedAt, double lat, double lon) {
        return expect(call(app, driver.credential(), HttpMethod.PUT, "/api/v1/drivers/me/location", null,
                Map.of("sessionId", session, "sequence", sequence, "capturedAt", capturedAt.toString(),
                        "lat", lat, "lon", lon)), HttpStatus.ACCEPTED);
    }

    private void assertLocation(ServletWebServerApplicationContext app, Driver driver, UUID session, long sequence,
            Instant capturedAt, String outcome, double lat, double lon) {
        JsonNode result = send(app, driver, session, sequence, capturedAt, lat, lon);
        assertThat(result.path("applied").asBoolean()).isFalse();
        assertThat(result.path("outcome").asText()).isEqualTo(outcome);
    }

    private UUID create(ServletWebServerApplicationContext app, OffsetDateTime readyAt) {
        var body = Map.of("orderId", UUID.randomUUID(), "pickup", Map.of("lat", PICKUP_LAT, "lon", PICKUP_LON),
                "dropoff", Map.of("lat", DROPOFF_LAT, "lon", DROPOFF_LON), "readyAt", readyAt.toString());
        return UUID.fromString(expect(call(app, operator, HttpMethod.POST, "/api/v1/deliveries", token(), body),
                HttpStatus.CREATED).path("id").asText());
    }

    private JsonNode waitForOffer(ServletWebServerApplicationContext app, Driver driver, UUID deliveryId) {
        return await().atMost(Duration.ofSeconds(10)).until(() -> {
            for (JsonNode offer : offers(app, driver.credential())) {
                if (deliveryId.toString().equals(offer.path("deliveryId").asText())) {
                    return offer;
                }
            }
            return null;
        }, value -> value != null);
    }

    private JsonNode offers(ServletWebServerApplicationContext app, String credential) {
        return expect(call(app, credential, HttpMethod.GET, "/api/v1/drivers/me/offers", null, null), HttpStatus.OK);
    }

    private JsonNode snapshot(ServletWebServerApplicationContext app, UUID delivery) {
        return expect(call(app, operator, HttpMethod.GET, "/api/v1/deliveries/" + delivery, null, null),
                HttpStatus.OK);
    }

    private JsonNode decisions(ServletWebServerApplicationContext app, UUID delivery) {
        return expect(call(app, operator, HttpMethod.GET, "/api/v1/dispatch/" + delivery + "/decisions", null, null),
                HttpStatus.OK);
    }

    private long offerCount(ServletWebServerApplicationContext app, UUID delivery) {
        return app.getBean(JdbcTemplate.class).queryForObject(
                "SELECT count(*) FROM offers WHERE delivery_id = ?", Long.class, delivery);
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
        return http.exchange("http://127.0.0.1:" + app.getWebServer().getPort() + path, method,
                new HttpEntity<>(body, headers), JsonNode.class);
    }

    private JsonNode expect(ResponseEntity<JsonNode> response, HttpStatus status) {
        assertThat(response.getStatusCode()).as("response %s", response.getBody()).isEqualTo(status);
        return response.getBody();
    }

    private static double latAtMeters(double meters) {
        return PICKUP_LAT + meters / METERS_PER_DEGREE_LAT;
    }

    private static String token() {
        return UUID.randomUUID().toString();
    }

    private record Driver(UUID id, String credential, UUID sessionId) {
        Driver withSession(UUID session) {
            return new Driver(id, credential, session);
        }
    }
}
