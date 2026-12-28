package com.smartdelivery.dispatch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.web.client.RestTemplateBuilder;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@Testcontainers
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class DispatchConcurrencyIT {
    private static final Duration WAIT = Duration.ofSeconds(15);
    private static final Pattern HTTP_PORT = Pattern.compile("Tomcat started on port (\\d+) \\(http\\)");

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17.6-alpine3.22");
    @Container
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7.4.12-alpine").withExposedPorts(6379);

    @TempDir
    static Path logs;

    private final String operator = token();
    private final TestRestTemplate http = new TestRestTemplate(new RestTemplateBuilder()
            .connectTimeout(Duration.ofSeconds(3)).readTimeout(Duration.ofSeconds(20)));
    private DriverManagerDataSource dataSource;
    private JdbcTemplate db;
    private Replica first;
    private Replica second;

    @BeforeAll
    void launchReplicas() throws Exception {
        dataSource = new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        db = new JdbcTemplate(dataSource);
        startReplicas();
    }

    @BeforeEach
    void resetDatabase() {
        flushRedis();
        db.execute("TRUNCATE dispatch_candidates, dispatch_attempts, idempotency_keys, delivery_history, outbox, offers, deliveries, drivers");
    }

    private void flushRedis() {
        try {
            REDIS.execInContainer("redis-cli", "FLUSHALL");
        } catch (Exception error) {
            throw new IllegalStateException("Could not reset Redis", error);
        }
    }

    @AfterAll
    void stopReplicas() throws InterruptedException {
        if (first != null) {
            first.stop();
        }
        if (second != null) {
            second.stop();
        }
    }

    @Test
    void t1_twoDriversAcceptOneRoundConcurrently() throws Exception {
        Driver alice = registerOnline();
        Driver bob = registerOnline();
        UUID delivery = create();
        UUID aliceOffer = waitForOffer(first, alice, delivery);
        UUID bobOffer = waitForOffer(second, bob, delivery);

        var results = race(List.of(
                () -> decide(first, alice, aliceOffer, "accept", token()),
                () -> decide(second, bob, bobOffer, "accept", token())));
        assertThat(results).extracting(ResponseEntity::getStatusCode)
                .containsExactlyInAnyOrder(HttpStatus.OK, HttpStatus.CONFLICT);
        JsonNode winner = results.stream().filter(result -> result.getStatusCode() == HttpStatus.OK)
                .findFirst().orElseThrow().getBody();
        assertThat(snapshot(second, delivery).path("delivery").path("driverId").asText())
                .isEqualTo(winner.path("driverId").asText());
        assertThat(db.queryForList("SELECT status FROM offers WHERE delivery_id = ? AND round = 1",
                String.class, delivery)).containsExactlyInAnyOrder("ACCEPTED", "CANCELLED");
        assertThat(eventCount(delivery, "DeliveryAssigned")).isEqualTo(1);
        assertThat(assignmentHistory(delivery)).isEqualTo(1);
    }

    @Test
    void t2_oneDriverAcceptsTwoOrdersConcurrently() throws Exception {
        Driver shared = registerOnline();
        Driver backup = registerOnline();
        UUID firstOrder = create();
        UUID firstOffer = waitForOffer(first, shared, firstOrder);
        UUID secondOrder = create();
        UUID secondOffer = waitForOffer(second, shared, secondOrder);

        var results = race(List.of(
                () -> decide(first, shared, firstOffer, "accept", token()),
                () -> decide(second, shared, secondOffer, "accept", token())));
        assertThat(results).extracting(ResponseEntity::getStatusCode)
                .containsExactlyInAnyOrder(HttpStatus.OK, HttpStatus.CONFLICT);
        assertThat(results.stream().filter(result -> result.getStatusCode() == HttpStatus.CONFLICT)
                .findFirst().orElseThrow().getBody().path("code").asText()).isEqualTo("DRIVER_UNAVAILABLE");
        UUID waiting = results.getFirst().getStatusCode() == HttpStatus.CONFLICT ? firstOrder : secondOrder;
        assertThat(snapshot(first, waiting).path("delivery").path("status").asText()).isEqualTo("SEARCHING");
        assertThat(db.queryForObject("""
                SELECT count(*) FROM deliveries WHERE driver_id = ? AND status IN ('ASSIGNED', 'PICKED_UP')
                """, Long.class, shared.id())).isEqualTo(1);
        assertThat(eventCount(firstOrder, "DeliveryAssigned") + eventCount(secondOrder, "DeliveryAssigned")).isEqualTo(1);
        UUID backupOffer = waitForOffer(second, backup, waiting);
        assertThat(decide(second, backup, backupOffer, "accept", token()).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(eventCount(waiting, "DeliveryAssigned")).isEqualTo(1);
    }

    @Test
    void t3_twentyRequestsReplayOneAcceptance() throws Exception {
        Driver driver = registerOnline();
        UUID delivery = create();
        UUID offer = waitForOffer(first, driver, delivery);
        String key = token();
        List<Callable<ResponseEntity<JsonNode>>> requests = new ArrayList<>();
        for (int index = 0; index < 20; index++) {
            Replica replica = index % 2 == 0 ? first : second;
            requests.add(() -> decide(replica, driver, offer, "accept", key));
        }

        var results = race(requests);
        assertThat(results).hasSize(20).allSatisfy(result -> {
            assertThat(result.getStatusCode()).isEqualTo(HttpStatus.OK);
            assertThat(result.getBody()).isEqualTo(results.getFirst().getBody());
        });
        assertThat(eventCount(delivery, "DeliveryAssigned")).isEqualTo(1);
        assertThat(assignmentHistory(delivery)).isEqualTo(1);
        assertThat(db.queryForObject("""
                SELECT count(*) FROM idempotency_keys WHERE actor_id = ? AND operation = 'accept' AND key = ?
                """, Long.class, driver.id(), key)).isEqualTo(1);
    }

    @Test
    void t4_reusingKeyForAnotherOfferDoesNotMutateState() {
        Driver driver = registerOnline();
        UUID delivery = create();
        UUID offer = waitForOffer(first, driver, delivery);
        UUID other = create();
        UUID different = waitForOffer(second, driver, other);
        String key = token();
        assertThat(decide(first, driver, offer, "accept", key).getStatusCode()).isEqualTo(HttpStatus.OK);

        var replay = decide(second, driver, different, "accept", key);
        assertThat(replay.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(replay.getBody().path("code").asText()).isEqualTo("KEY_REUSED");
        assertThat(offerStatus(different)).isEqualTo("PENDING");
        assertThat(eventCount(delivery, "DeliveryAssigned")).isEqualTo(1);
        assertThat(eventCount(other, "DeliveryAssigned")).isZero();
        assertThat(assignmentHistory(other)).isZero();
    }

    @Test
    void t5_deadlinePassesWhileAcceptanceWaitsOnDeliveryLock() throws Exception {
        Driver driver = registerOnline();
        UUID delivery = create();
        UUID offer = waitForOffer(first, driver, delivery);

        try (Connection holder = lockDelivery(delivery); var client = Executors.newSingleThreadExecutor()) {
            Future<ResponseEntity<JsonNode>> response = client.submit(
                    () -> decide(second, driver, offer, "accept", token()));
            try {
                int blocker = backendPid(holder);
                await().atMost(WAIT).until(() -> Boolean.TRUE.equals(db.queryForObject("""
                        SELECT EXISTS (SELECT 1 FROM pg_stat_activity
                            WHERE ? = ANY(pg_blocking_pids(pid)) AND query LIKE '%FROM deliveries%FOR UPDATE%')
                        """, Boolean.class, blocker)));
                db.update("UPDATE offers SET expires_at = clock_timestamp() + interval '1 second' WHERE id = ?", offer);
                await().atMost(WAIT).until(() -> Boolean.TRUE.equals(db.queryForObject("""
                        SELECT expires_at <= clock_timestamp() FROM offers WHERE id = ?
                        """, Boolean.class, offer)));
            } finally {
                holder.rollback();
            }
            var result = response.get(15, TimeUnit.SECONDS);
            assertThat(result.getStatusCode()).isEqualTo(HttpStatus.GONE);
            assertThat(result.getBody().path("code").asText()).isEqualTo("OFFER_EXPIRED");
        }
        assertThat(snapshot(first, delivery).path("delivery").path("status").asText()).isEqualTo("SEARCHING");
        assertThat(eventCount(delivery, "DeliveryAssigned")).isZero();
        assertThat(assignmentHistory(delivery)).isZero();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void t6_twoRestartedReplicasRecoverExactlyOneNewRound(boolean commitBeforeRestart) throws Exception {
        Driver original = registerOnline();
        Driver sibling = registerOnline();
        UUID delivery = create();
        UUID oldOffer = waitForOffer(first, original, delivery);
        UUID siblingOffer = waitForOffer(second, sibling, delivery);

        Driver replacement = registerOnline();
        Driver otherReplacement = registerOnline();
        stopReplicas();
        try (Connection holder = lockDelivery(delivery)) {
            try (var offerUpdate = holder.prepareStatement("""
                    UPDATE offers SET expires_at = clock_timestamp() - interval '1 second' WHERE delivery_id = ?
                    """);
                 var deliveryUpdate = holder.prepareStatement("""
                    UPDATE deliveries SET next_attempt_at = clock_timestamp() - interval '1 second' WHERE id = ?
                    """)) {
                offerUpdate.setObject(1, delivery);
                offerUpdate.executeUpdate();
                deliveryUpdate.setObject(1, delivery);
                deliveryUpdate.executeUpdate();
            }
            if (commitBeforeRestart) {
                holder.commit();
                assertThat(db.queryForObject("""
                        SELECT next_attempt_at < clock_timestamp() AND NOT EXISTS (
                            SELECT 1 FROM offers WHERE delivery_id = deliveries.id AND expires_at >= clock_timestamp()
                        ) FROM deliveries WHERE id = ?
                        """, Boolean.class, delivery)).isTrue();
                startReplicas();
            } else {
                startReplicas();
                holder.commit();
            }
        }
        sendLocation(second, replacement, 2);
        sendLocation(first, otherReplacement, 2);

        UUID replacementOffer = waitForOffer(second, replacement, delivery);
        UUID otherOffer = waitForOffer(first, otherReplacement, delivery);
        assertThat(offerStatus(oldOffer)).isEqualTo("EXPIRED");
        assertThat(offerStatus(siblingOffer)).isEqualTo("EXPIRED");
        assertThat(snapshot(first, delivery).path("delivery").path("round").asInt()).isEqualTo(2);
        assertThat(db.queryForList("SELECT round FROM offers WHERE delivery_id = ? ORDER BY round",
                Integer.class, delivery)).containsExactly(1, 1, 2, 2);
        assertThat(eventCount(delivery, "OfferExpired")).isEqualTo(2);
        assertThat(eventCount(delivery, "OfferCreated")).isEqualTo(4);
        assertThat(decide(first, original, oldOffer, "accept", token()).getStatusCode()).isEqualTo(HttpStatus.GONE);
        assertThat(decide(second, sibling, siblingOffer, "accept", token()).getStatusCode()).isEqualTo(HttpStatus.GONE);
        assertThat(eventCount(delivery, "DeliveryAssigned")).isZero();

        assertThat(decide(second, replacement, replacementOffer, "reject", token()).getStatusCode())
                .isEqualTo(HttpStatus.OK);
        assertThat(snapshot(first, delivery).path("delivery").path("round").asInt()).isEqualTo(2);
        assertThat(db.queryForObject("""
                SELECT d.next_attempt_at = o.expires_at FROM deliveries d JOIN offers o ON o.delivery_id = d.id
                WHERE o.id = ?
                """, Boolean.class, otherOffer)).isTrue();
        assertThat(decide(first, otherReplacement, otherOffer, "accept", token()).getStatusCode())
                .isEqualTo(HttpStatus.OK);
        assertThat(eventCount(delivery, "DeliveryAssigned")).isEqualTo(1);
    }

    @Test
    void lockedDriverDoesNotDelayOffersToAvailableDrivers() throws Exception {
        List<Driver> drivers = List.of(registerOnline(), registerOnline(), registerOnline());
        UUID locked = db.queryForObject("SELECT id FROM drivers ORDER BY id LIMIT 1", UUID.class);
        List<Driver> available = drivers.stream().filter(driver -> !driver.id().equals(locked)).toList();
        Driver firstAvailable = available.getFirst();
        Driver secondAvailable = available.getLast();

        try (Connection holder = lockRow("SELECT id FROM drivers WHERE id = ? FOR UPDATE", locked)) {
            UUID delivery = create();
            UUID firstOffer = waitForOffer(first, firstAvailable, delivery);
            UUID secondOffer = waitForOffer(second, secondAvailable, delivery);
            assertThat(db.queryForList("""
                    SELECT driver_id FROM offers WHERE delivery_id = ?
                    """, UUID.class, delivery)).containsExactlyInAnyOrder(firstAvailable.id(), secondAvailable.id());
            assertThat(db.queryForObject("""
                    SELECT count(DISTINCT expires_at) = 1 AND bool_and(expires_at > clock_timestamp())
                    FROM offers WHERE delivery_id = ?
                    """, Boolean.class, delivery)).isTrue();
            expect(decide(first, firstAvailable, firstOffer, "accept", token()), HttpStatus.OK);
            assertThat(offerStatus(secondOffer)).isEqualTo("CANCELLED");
            holder.rollback();
        }
    }

    @Test
    void cancellationRacingAcceptanceLeavesNoActiveAssignment() throws Exception {
        Driver driver = registerOnline();
        UUID delivery = create();
        UUID offer = waitForOffer(first, driver, delivery);
        String path = "/api/v1/deliveries/" + delivery;

        var results = race(List.of(
                () -> decide(first, driver, offer, "accept", token()),
                () -> call(second, operator, HttpMethod.POST, path + "/cancel", token(), null)));
        expect(results.get(1), HttpStatus.OK);
        boolean accepted = results.getFirst().getStatusCode() == HttpStatus.OK;
        if (!accepted) {
            assertThat(expect(results.getFirst(), HttpStatus.CONFLICT).path("code").asText())
                    .isEqualTo("OFFER_UNAVAILABLE");
        }
        assertThat(offerStatus(offer)).isEqualTo(accepted ? "ACCEPTED" : "CANCELLED");
        assertThat(snapshot(first, delivery).path("delivery").path("status").asText()).isEqualTo("CANCELLED");
        assertThat(eventCount(delivery, "DeliveryAssigned")).isEqualTo(accepted ? 1 : 0);
        assertThat(eventCount(delivery, "DeliveryCancelled")).isEqualTo(1);
        assertThat(db.queryForObject("SELECT idle_since IS NOT NULL FROM drivers WHERE id = ?",
                Boolean.class, driver.id())).isTrue();
    }

    @Test
    void cancellationAfterPickupCommitsOneSupportRequestAcrossReplicas() throws Exception {
        Driver driver = registerOnline();
        UUID delivery = create();
        UUID offer = waitForOffer(first, driver, delivery);
        expect(decide(first, driver, offer, "accept", token()), HttpStatus.OK);
        String path = "/api/v1/deliveries/" + delivery;
        expect(call(first, driver.credential(), HttpMethod.POST, path + "/pickup", token(), null), HttpStatus.OK);

        String key = token();
        var results = race(List.of(
                () -> call(first, operator, HttpMethod.POST, path + "/cancel", key, null),
                () -> call(second, operator, HttpMethod.POST, path + "/cancel", key, null),
                () -> call(second, operator, HttpMethod.POST, path + "/cancel", token(), null)));
        results.forEach(response -> assertError(response, HttpStatus.CONFLICT, "MANUAL_SUPPORT_REQUIRED"));
        assertThat(results.getFirst().getBody()).isEqualTo(results.get(1).getBody());
        var snapshot = snapshot(second, delivery);
        assertThat(snapshot.path("delivery").path("status").asText()).isEqualTo("PICKED_UP");
        assertThat(snapshot.path("delivery").path("driverId").asText()).isEqualTo(driver.id().toString());
        assertThat(snapshot.path("history")).filteredOn(entry ->
                "MANUAL_SUPPORT_REQUESTED".equals(entry.path("reason").asText())).singleElement()
                .satisfies(entry -> {
                    assertThat(entry.path("fromStatus").asText()).isEqualTo("PICKED_UP");
                    assertThat(entry.path("toStatus").asText()).isEqualTo("PICKED_UP");
                });
        assertThat(eventCount(delivery, "DeliveryManualSupportRequested")).isEqualTo(1);
        assertThat(eventCount(delivery, "DeliveryCancelled")).isZero();
    }

    @Test
    void invalidDatesAndNumericEnumsReturnStructuredBadRequests() {
        var body = new java.util.HashMap<String, Object>(Map.of("orderId", UUID.randomUUID(),
                "pickup", Map.of("lat", 0, "lon", 0), "dropoff", Map.of("lat", 1, "lon", 1)));
        for (String date : List.of("+300000-01-01T00:00:00Z", "-5000-01-01T00:00:00Z",
                "+294276-12-31T23:59:59.999999500Z")) {
            body.put("readyAt", date);
            assertError(call(first, operator, HttpMethod.POST, "/api/v1/deliveries", token(), body),
                    HttpStatus.BAD_REQUEST, "INVALID_REQUEST");
        }
        body.put("readyAt", OffsetDateTime.now().toString());
        body.put("requiredVehicle", 0);
        assertError(call(first, operator, HttpMethod.POST, "/api/v1/deliveries", token(), body),
                HttpStatus.BAD_REQUEST, "INVALID_REQUEST");
        assertError(call(first, operator, HttpMethod.POST, "/api/v1/drivers", token(),
                Map.of("vehicle", 0, "token", token())), HttpStatus.BAD_REQUEST, "INVALID_REQUEST");
        assertThat(db.queryForObject("SELECT count(*) FROM deliveries", Long.class)).isZero();
        assertThat(db.queryForObject("SELECT count(*) FROM drivers", Long.class)).isZero();
        body.put("requiredVehicle", "ANY");
        expect(call(first, operator, HttpMethod.POST, "/api/v1/deliveries", token(), body), HttpStatus.CREATED);
    }

    private void assertError(ResponseEntity<JsonNode> response, HttpStatus status, String code) {
        JsonNode body = expect(response, status);
        assertThat(body.size()).isEqualTo(3);
        assertThat(body.path("code").asText()).isEqualTo(code);
        assertThat(body.path("description").asText()).isNotBlank();
        assertThat(UUID.fromString(body.path("traceId").asText())).isNotNull();
    }

    private void startReplicas() throws Exception {
        first = startReplica();
        second = startReplica();
        first.awaitPort();
        second.awaitPort();
        assertThat(first.process.pid()).isNotEqualTo(second.process.pid());
        expect(call(first, null, HttpMethod.GET, "/actuator/health", null, null), HttpStatus.OK);
        expect(call(second, null, HttpMethod.GET, "/actuator/health", null, null), HttpStatus.OK);
    }

    private Replica startReplica() throws IOException {
        String executable = System.getProperty("os.name").startsWith("Windows") ? "java.exe" : "java";
        Path java = Path.of(System.getProperty("java.home"), "bin", executable);
        Path jar = Path.of(System.getProperty("dispatch.test.jar"));
        Path output = Files.createTempFile(logs, "replica-", ".log");
        var process = new ProcessBuilder(java.toString(), "-jar", jar.toString(), "--spring.profiles.active=demo",
                "--server.port=0", "--dispatch.demo.poll-ms=100", "--dispatch.demo.offer-seconds=90",
                "--dispatch.demo.parallel-offers=2", "--spring.datasource.url=" + POSTGRES.getJdbcUrl(),
                "--spring.datasource.username=" + POSTGRES.getUsername(),
                "--spring.datasource.password=" + POSTGRES.getPassword(),
                "--spring.data.redis.host=" + REDIS.getHost(),
                "--spring.data.redis.port=" + REDIS.getMappedPort(6379));
        process.environment().put("DEMO_OPERATOR_TOKEN", operator);
        return new Replica(process.redirectErrorStream(true).redirectOutput(output.toFile()).start(), output);
    }

    private Connection lockDelivery(UUID id) throws SQLException {
        return lockRow("SELECT id FROM deliveries WHERE id = ? FOR UPDATE", id);
    }

    private Connection lockRow(String sql, UUID id) throws SQLException {
        Connection connection = dataSource.getConnection();
        try {
            connection.setAutoCommit(false);
            try (var statement = connection.prepareStatement(sql)) {
                statement.setObject(1, id);
                statement.executeQuery().close();
            }
            return connection;
        } catch (SQLException error) {
            connection.close();
            throw error;
        }
    }

    private int backendPid(Connection holder) throws SQLException {
        try (var statement = holder.createStatement(); var result = statement.executeQuery("SELECT pg_backend_pid()")) {
            result.next();
            return result.getInt(1);
        }
    }

    private Driver registerOnline() {
        String credential = token();
        JsonNode registered = expect(call(first, operator, HttpMethod.POST, "/api/v1/drivers", token(),
                Map.of("vehicle", "MOTORCYCLE", "token", credential)), HttpStatus.CREATED);
        JsonNode session = expect(call(second, credential, HttpMethod.PUT, "/api/v1/drivers/me/availability", token(),
                Map.of("online", true)), HttpStatus.OK);
        Driver driver = new Driver(UUID.fromString(registered.path("id").asText()), credential,
                UUID.fromString(session.path("sessionId").asText()));
        sendLocation(first, driver, 1);
        return driver;
    }

    private void sendLocation(Replica replica, Driver driver, long sequence) {
        JsonNode result = expect(call(replica, driver.credential(), HttpMethod.PUT, "/api/v1/drivers/me/location", null,
                Map.of("sessionId", driver.sessionId(), "sequence", sequence,
                        "capturedAt", OffsetDateTime.now().toString(),
                        "lat", -23.5505, "lon", -46.6333)), HttpStatus.ACCEPTED);
        assertThat(result.path("applied").asBoolean()).isTrue();
    }

    private UUID create() {
        var body = Map.of("orderId", UUID.randomUUID(), "pickup", Map.of("lat", -23.5505, "lon", -46.6333),
                "dropoff", Map.of("lat", -23.5614, "lon", -46.6559), "readyAt", OffsetDateTime.now().toString());
        return UUID.fromString(expect(call(first, operator, HttpMethod.POST, "/api/v1/deliveries", token(), body),
                HttpStatus.CREATED).path("id").asText());
    }

    private UUID waitForOffer(Replica replica, Driver driver, UUID deliveryId) {
        return await().atMost(WAIT).until(() -> {
            JsonNode offers = expect(call(replica, driver.credential(), HttpMethod.GET, "/api/v1/drivers/me/offers",
                    null, null), HttpStatus.OK);
            for (JsonNode offer : offers) {
                if (deliveryId.toString().equals(offer.path("deliveryId").asText())) {
                    return UUID.fromString(offer.path("id").asText());
                }
            }
            return null;
        }, java.util.Objects::nonNull);
    }

    private ResponseEntity<JsonNode> decide(Replica replica, Driver driver, UUID offer, String action, String key) {
        return call(replica, driver.credential(), HttpMethod.POST, "/api/v1/offers/" + offer + "/" + action, key, null);
    }

    private JsonNode snapshot(Replica replica, UUID deliveryId) {
        return expect(call(replica, operator, HttpMethod.GET, "/api/v1/deliveries/" + deliveryId,
                null, null), HttpStatus.OK);
    }

    private long eventCount(UUID deliveryId, String type) {
        return db.queryForObject("SELECT count(*) FROM outbox WHERE aggregate_id = ? AND type = ?",
                Long.class, deliveryId, type);
    }

    private long assignmentHistory(UUID deliveryId) {
        return db.queryForObject("""
                SELECT count(*) FROM delivery_history WHERE delivery_id = ? AND to_status = 'ASSIGNED'
                """, Long.class, deliveryId);
    }

    private String offerStatus(UUID offer) {
        return db.queryForObject("SELECT status FROM offers WHERE id = ?", String.class, offer);
    }

    private ResponseEntity<JsonNode> call(Replica replica, String bearer, HttpMethod method, String path,
            String key, Object body) {
        HttpHeaders headers = new HttpHeaders();
        if (bearer != null) {
            headers.setBearerAuth(bearer);
        }
        if (key != null) {
            headers.set("Idempotency-Key", key);
        }
        return http.exchange("http://127.0.0.1:" + replica.port + path, method,
                new HttpEntity<>(body, headers), JsonNode.class);
    }

    private JsonNode expect(ResponseEntity<JsonNode> response, HttpStatus status) {
        assertThat(response.getStatusCode()).as("response %s", response.getBody()).isEqualTo(status);
        return response.getBody();
    }

    private List<ResponseEntity<JsonNode>> race(List<Callable<ResponseEntity<JsonNode>>> actions) throws Exception {
        var barrier = new CyclicBarrier(actions.size());
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<ResponseEntity<JsonNode>>> futures = new ArrayList<>();
            for (Callable<ResponseEntity<JsonNode>> action : actions) {
                futures.add(executor.submit(() -> {
                    barrier.await(10, TimeUnit.SECONDS);
                    return action.call();
                }));
            }
            List<ResponseEntity<JsonNode>> results = new ArrayList<>();
            for (var future : futures) {
                results.add(future.get(20, TimeUnit.SECONDS));
            }
            return results;
        }
    }

    private static String token() {
        return UUID.randomUUID().toString();
    }

    private record Driver(UUID id, String credential, UUID sessionId) {}

    private static final class Replica {
        private final Process process;
        private final Path log;
        private int port;

        private Replica(Process process, Path log) {
            this.process = process;
            this.log = log;
        }

        private void awaitPort() throws IOException {
            try {
                port = await().atMost(Duration.ofSeconds(45)).until(() -> {
                    if (!process.isAlive()) {
                        throw new IllegalStateException("Replica exited before starting");
                    }
                    var match = HTTP_PORT.matcher(Files.readString(log));
                    return match.find() ? Integer.parseInt(match.group(1)) : 0;
                }, value -> value > 0);
            } catch (RuntimeException error) {
                throw new IllegalStateException("Replica did not start:\n" + Files.readString(log), error);
            }
        }

        private void stop() throws InterruptedException {
            if (!process.isAlive()) {
                return;
            }
            process.destroy();
            if (!process.waitFor(10, TimeUnit.SECONDS)) {
                process.destroyForcibly().waitFor(10, TimeUnit.SECONDS);
            }
        }
    }
}
