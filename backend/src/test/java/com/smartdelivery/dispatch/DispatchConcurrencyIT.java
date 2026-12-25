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
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.web.client.RestTemplateBuilder;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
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
        db.execute("TRUNCATE idempotency_keys, delivery_history, outbox, offers, deliveries, drivers");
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
        UUID secondOrder = create();
        UUID firstOffer = waitForOffer(first, shared, firstOrder);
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
        UUID other = create();
        UUID offer = waitForOffer(first, driver, delivery);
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

    @Test
    void t6_twoRestartedReplicasRecoverExactlyOneNewRound() throws Exception {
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
            startReplicas();
            holder.commit();
        }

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
                "--spring.datasource.password=" + POSTGRES.getPassword());
        process.environment().put("DEMO_OPERATOR_TOKEN", operator);
        return new Replica(process.redirectErrorStream(true).redirectOutput(output.toFile()).start(), output);
    }

    private Connection lockDelivery(UUID id) throws SQLException {
        Connection connection = dataSource.getConnection();
        try {
            connection.setAutoCommit(false);
            try (var statement = connection.prepareStatement("SELECT id FROM deliveries WHERE id = ? FOR UPDATE")) {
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
        expect(call(second, credential, HttpMethod.PUT, "/api/v1/drivers/me/availability", token(),
                Map.of("online", true)), HttpStatus.OK);
        return new Driver(UUID.fromString(registered.path("id").asText()), credential);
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

    private record Driver(UUID id, String credential) {}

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
