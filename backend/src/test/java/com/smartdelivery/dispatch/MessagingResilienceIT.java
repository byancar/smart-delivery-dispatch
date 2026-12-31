package com.smartdelivery.dispatch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import com.fasterxml.jackson.databind.JsonNode;
import com.smartdelivery.dispatch.messaging.service.OutboxPublisher;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.web.servlet.context.ServletWebServerApplicationContext;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.utility.DockerImageName;

@Testcontainers
@org.junit.jupiter.api.TestMethodOrder(org.junit.jupiter.api.MethodOrderer.OrderAnnotation.class)
class MessagingResilienceIT {
    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17.6-alpine3.22");
    @Container
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7.4.12-alpine")
            .withExposedPorts(6379).withCommand("sh", "-c",
                    "while true; do redis-server --appendonly yes --appendfsync always; done");
    @Container
    static final KafkaContainer KAFKA = new KafkaContainer(DockerImageName.parse("apache/kafka:3.9.2"));

    private final TestRestTemplate http = new TestRestTemplate();
    private final String operator = token();

    @Test
    @org.junit.jupiter.api.Order(1)
    void t7AckBeforeRollbackIsRedeliveredAndEffectsCommitOnce() {
        String delivery;
        String event;
        try (var app = start(false)) {
            delivery = create(app);
            var db = app.getBean(JdbcTemplate.class);
            event = db.queryForObject("SELECT event_id::text FROM outbox WHERE aggregate_id = ? AND type = 'DeliveryCreated'",
                    String.class, UUID.fromString(delivery));
            var outbox = app.getBean(OutboxPublisher.class);
            await().atMost(Duration.ofSeconds(15)).untilAsserted(() ->
                    assertThatThrownBy(() -> app.getBean(TransactionTemplate.class).executeWithoutResult(status -> {
                        if (!outbox.publishNext()) {
                            throw new IllegalStateException("Not published");
                        }
                        throw new SimulatedCrash();
                    })).isInstanceOf(SimulatedCrash.class));
            assertThat(db.queryForObject("SELECT published_at IS NULL FROM outbox WHERE event_id = ?",
                    Boolean.class, UUID.fromString(event))).isTrue();
        }
        try (var app = start(true); var records = new KafkaConsumer<>(Map.of(
                "bootstrap.servers", KAFKA.getBootstrapServers(), "group.id", token(),
                "auto.offset.reset", "earliest", "enable.auto.commit", false),
                new StringDeserializer(), new StringDeserializer())) {
            records.subscribe(List.of("delivery.events"));
            List<String> matching = new ArrayList<>();
            await().atMost(Duration.ofSeconds(35)).untilAsserted(() -> {
                records.poll(Duration.ofMillis(300)).forEach(record -> {
                    if (record.key().equals(delivery) && record.value().contains(event)) {
                        matching.add(record.value());
                    }
                });
                assertThat(matching).hasSize(2);
                assertThat(app.getBean(JdbcTemplate.class).queryForObject(
                        "SELECT count(*) FROM dispatch_notifications WHERE event_id = ?", Integer.class,
                        UUID.fromString(event))).isEqualTo(1);
            });
        }
    }

    @Test
    @org.junit.jupiter.api.Order(2)
    void t8AcceptCommitsWithBrokerDownAndDrainsOnRecovery() {
        try (var app = start(true)) {
            Driver driver = driver(app);
            fix(app, driver, 1, Instant.now());
            await().atMost(Duration.ofSeconds(15)).untilAsserted(() ->
                    assertThat(latest(app, driver).getStatusCode().value()).isEqualTo(200));
            String delivery = create(app);
            String offer = awaitOffer(app, driver, delivery);
            var docker = KAFKA.getDockerClient();
            docker.pauseContainerCmd(KAFKA.getContainerId()).exec();
            try {
                assertThat(call(app, HttpMethod.POST, "/offers/" + offer + "/accept", driver.token(), null)
                        .getStatusCode().value()).isEqualTo(200);
                assertThat(call(app, HttpMethod.GET, "/deliveries/" + delivery, operator, null)
                        .getBody().path("delivery").path("status").asText()).isEqualTo("ASSIGNED");
                assertThat(pendingAssignment(app, delivery)).isEqualTo(1);
                assertThat(sendFix(app, driver, 2, Instant.now()).getStatusCode().value()).isEqualTo(503);
            } finally {
                docker.unpauseContainerCmd(KAFKA.getContainerId()).exec();
            }
            await().atMost(Duration.ofSeconds(40)).untilAsserted(() -> {
                assertThat(pendingAssignment(app, delivery)).isZero();
                assertThat(app.getBean(JdbcTemplate.class).queryForObject("""
                        SELECT count(*) FROM dispatch_notifications WHERE delivery_id = ? AND type = 'DeliveryAssigned'
                        """, Integer.class, UUID.fromString(delivery))).isEqualTo(1);
            });
        }
    }

    @Test
    @org.junit.jupiter.api.Order(3)
    void t9OutOfOrderDuplicateAndPreviousSessionCannotReplaceLatestFix() {
        try (var app = start(true)) {
            Driver old = driver(app);
            availability(app, old.token(), false);
            Driver current = new Driver(old.token(), availability(app, old.token(), true));
            Instant captured = Instant.now();
            fix(app, current, 12, captured);
            fix(app, current, 10, captured.plusMillis(1));
            fix(app, current, 12, captured.plusMillis(2));
            fix(app, old, 99, captured.plusMillis(3));
            try (var admin = org.apache.kafka.clients.admin.Admin.create(
                    Map.of("bootstrap.servers", KAFKA.getBootstrapServers()))) {
                await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> {
                    var offsets = admin.listConsumerGroupOffsets("dispatch-location-v1")
                            .partitionsToOffsetAndMetadata().get(3, TimeUnit.SECONDS);
                    assertThat(offsets).isNotEmpty();
                    var ends = new java.util.HashMap<org.apache.kafka.common.TopicPartition,
                            org.apache.kafka.clients.admin.OffsetSpec>();
                    offsets.keySet().forEach(partition -> ends.put(partition,
                            org.apache.kafka.clients.admin.OffsetSpec.latest()));
                    var latest = admin.listOffsets(ends).all().get(3, TimeUnit.SECONDS);
                    latest.forEach((partition, offset) -> assertThat(offsets.get(partition).offset())
                            .isEqualTo(offset.offset()));
                    var fix = latest(app, current).getBody();
                    assertThat(fix.path("sequence").asLong()).isEqualTo(12);
                    assertThat(Instant.parse(fix.path("capturedAt").asText()))
                            .isEqualTo(captured.truncatedTo(java.time.temporal.ChronoUnit.MICROS));
                });
            }
        }
    }

    @Test
    @org.junit.jupiter.api.Order(4)
    void t10RedisRestartRequiresAnotherFreshFix() throws Exception {
        try (var app = start(true)) {
            Driver driver = driver(app);
            fix(app, driver, 1, Instant.now().minusSeconds(3));
            await().atMost(Duration.ofSeconds(10)).untilAsserted(() ->
                    assertThat(latest(app, driver).getStatusCode().value()).isEqualTo(200));
            await().atMost(Duration.ofSeconds(16)).untilAsserted(() ->
                    assertThat(latest(app, driver).getStatusCode().value()).isEqualTo(404));
            String previousRun = redisRunId();
            assertThat(REDIS.execInContainer("redis-cli", "SHUTDOWN").getExitCode()).isZero();
            await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> {
                assertThat(redisRunId()).isNotBlank().isNotEqualTo(previousRun);
            });
            await().atMost(Duration.ofSeconds(15)).untilAsserted(() ->
                    assertThat(latest(app, driver).getStatusCode().value()).isEqualTo(404));
            String delivery = create(app);
            await().atMost(Duration.ofSeconds(12)).untilAsserted(() ->
                    assertThat(call(app, HttpMethod.GET, "/dispatch/" + delivery + "/decisions", operator, null)
                            .getBody().path("attempts").findValuesAsText("outcome")).contains("NO_CANDIDATES"));
            fix(app, driver, 2, Instant.now());
            assertThat(awaitOffer(app, driver, delivery)).isNotBlank();
        }
    }

    @Test
    @org.junit.jupiter.api.Order(5)
    void verifyStreamRequiresOperatorAndSnapshotRecoversMissedDeliveries() throws Exception {
        try (var app = start(true); var client = HttpClient.newHttpClient()) {
            assertThat(call(app, HttpMethod.GET, "/events", null, null).getStatusCode().value()).isEqualTo(401);
            assertThat(call(app, HttpMethod.GET, "/events", driver(app).token(), null).getStatusCode().value())
                    .isEqualTo(403);
            String observable;
            try (var stream = openStream(app, client)) {
                assertThat(stream.ready().get(10, TimeUnit.SECONDS)).isTrue();
                observable = create(app);
                assertThat(stream.contains(observable).get(20, TimeUnit.SECONDS)).isTrue();
            }
            String missed = create(app);
            try (var stream = openStream(app, client)) {
                assertThat(stream.ready().get(10, TimeUnit.SECONDS)).isTrue();
                assertThat(call(app, HttpMethod.GET, "/dispatch/snapshot", operator, null).getBody()
                        .path("deliveries").findValuesAsText("id")).contains(observable, missed);
            }
        }
    }

    @Test
    @org.junit.jupiter.api.Order(6)
    void invalidRecordGoesToDeadLetterTopicWithOriginalKeyAndPayload() throws Exception {
        try (var app = start(true); var records = new KafkaConsumer<>(Map.of(
                "bootstrap.servers", KAFKA.getBootstrapServers(), "group.id", token(), "auto.offset.reset", "earliest"),
                new StringDeserializer(), new StringDeserializer());
             var publisher = new org.apache.kafka.clients.producer.KafkaProducer<>(Map.of(
                     "bootstrap.servers", KAFKA.getBootstrapServers()),
                     new org.apache.kafka.common.serialization.StringSerializer(),
                     new org.apache.kafka.common.serialization.StringSerializer())) {
            records.subscribe(List.of("driver.location.updated.DLT"));
            String key = token();
            publisher.send(new org.apache.kafka.clients.producer.ProducerRecord<>("driver.location.updated", key, "{}"))
                    .get(10, TimeUnit.SECONDS);
            List<String> payloads = new ArrayList<>();
            await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> {
                records.poll(Duration.ofMillis(300)).forEach(record -> {
                    if (key.equals(record.key())) {
                        payloads.add(record.value());
                    }
                });
                assertThat(payloads).containsExactly("{}");
            });
        }
    }

    private Stream openStream(ServletWebServerApplicationContext app, HttpClient client) throws Exception {
        var request = HttpRequest.newBuilder(URI.create(url(app, "/events")))
                .header("Authorization", "Bearer " + operator).build();
        var response = client.sendAsync(request, HttpResponse.BodyHandlers.ofInputStream()).get(10, TimeUnit.SECONDS);
        assertThat(response.statusCode()).isEqualTo(200);
        return new Stream(new java.io.BufferedReader(new java.io.InputStreamReader(response.body())));
    }

    record Stream(java.io.BufferedReader reader) implements AutoCloseable {
        java.util.concurrent.CompletableFuture<Boolean> ready() {
            return contains("event:ready");
        }

        java.util.concurrent.CompletableFuture<Boolean> contains(String text) {
            return java.util.concurrent.CompletableFuture.supplyAsync(() -> reader.lines().anyMatch(line -> line.contains(text)));
        }

        @Override
        public void close() throws java.io.IOException {
            reader.close();
        }
    }

    private ServletWebServerApplicationContext start(boolean outboxEnabled) {
        return (ServletWebServerApplicationContext) new SpringApplicationBuilder(SmartDeliveryDispatchApplication.class)
                .profiles("demo", "messaging").run("--server.port=0", "--DEMO_OPERATOR_TOKEN=" + operator,
                        "--spring.datasource.url=" + POSTGRES.getJdbcUrl(),
                        "--spring.datasource.username=" + POSTGRES.getUsername(),
                        "--spring.datasource.password=" + POSTGRES.getPassword(),
                        "--spring.data.redis.host=" + REDIS.getHost(), "--spring.data.redis.port=" + REDIS.getMappedPort(6379),
                        "--spring.kafka.bootstrap-servers=" + KAFKA.getBootstrapServers(),
                        "--dispatch.messaging.outbox.enabled=" + outboxEnabled, "--dispatch.demo.poll-ms=150",
                        "--dispatch.demo.retry-seconds=1", "--dispatch.demo.offer-seconds=35",
                        "--dispatch.location.max-age-seconds=12");
    }

    private String create(ServletWebServerApplicationContext app) {
        var response = call(app, HttpMethod.POST, "/deliveries", operator,
                Map.of("orderId", token(), "pickup", Map.of("lat", -23.5505, "lon", -46.6333),
                        "dropoff", Map.of("lat", -23.5614, "lon", -46.6559),
                        "readyAt", Instant.now().plusSeconds(300).toString()));
        assertThat(response.getStatusCode().value()).isEqualTo(201);
        return response.getBody().path("id").asText();
    }

    private Driver driver(ServletWebServerApplicationContext app) {
        String token = token();
        assertThat(call(app, HttpMethod.POST, "/drivers", operator, Map.of("vehicle", "MOTORCYCLE", "token", token))
                .getStatusCode().value()).isEqualTo(201);
        return new Driver(token, availability(app, token, true));
    }

    private String redisRunId() throws Exception {
        return REDIS.execInContainer("redis-cli", "INFO", "server").getStdout().lines()
                .filter(line -> line.startsWith("run_id:")).findFirst().orElse("");
    }

    private String availability(ServletWebServerApplicationContext app, String token, boolean online) {
        var response = call(app, HttpMethod.PUT, "/drivers/me/availability", token, Map.of("online", online));
        assertThat(response.getStatusCode().value()).isEqualTo(200);
        return response.getBody().path("sessionId").asText();
    }

    private void fix(ServletWebServerApplicationContext app, Driver driver, int sequence, Instant captured) {
        assertThat(sendFix(app, driver, sequence, captured).getBody().path("queued").asBoolean()).isTrue();
    }

    private void fix(ServletWebServerApplicationContext app, Driver driver, int sequence, Instant captured, double lat) {
        assertThat(sendFix(app, driver, sequence, captured, lat).getBody().path("queued").asBoolean()).isTrue();
    }

    private ResponseEntity<JsonNode> sendFix(ServletWebServerApplicationContext app, Driver driver, int sequence,
                                             Instant captured) {
        return sendFix(app, driver, sequence, captured, -23.5505);
    }

    private ResponseEntity<JsonNode> sendFix(ServletWebServerApplicationContext app, Driver driver, int sequence,
                                             Instant captured, double lat) {
        return call(app, HttpMethod.PUT, "/drivers/me/location", driver.token(), Map.of("sessionId", driver.session(),
                "sequence", sequence, "capturedAt", captured.toString(), "lat", lat, "lon", -46.6333));
    }

    private ResponseEntity<JsonNode> latest(ServletWebServerApplicationContext app, Driver driver) {
        return call(app, HttpMethod.GET, "/drivers/me/location", driver.token(), null);
    }

    private String awaitOffer(ServletWebServerApplicationContext app, Driver driver, String delivery) {
        return await().atMost(Duration.ofSeconds(20)).until(() -> {
            for (var offer : call(app, HttpMethod.GET, "/drivers/me/offers", driver.token(), null).getBody()) {
                if (offer.path("deliveryId").asText().equals(delivery)) {
                    return offer.path("id").asText();
                }
            }
            return null;
        }, java.util.Objects::nonNull);
    }

    private int pendingAssignment(ServletWebServerApplicationContext app, String delivery) {
        return app.getBean(JdbcTemplate.class).queryForObject("""
                SELECT count(*) FROM outbox WHERE aggregate_id = ? AND type = 'DeliveryAssigned' AND published_at IS NULL
                """, Integer.class, UUID.fromString(delivery));
    }

    private ResponseEntity<JsonNode> call(ServletWebServerApplicationContext app, HttpMethod method, String path,
                                          String token, Object body) {
        var headers = new HttpHeaders();
        if (token != null) {
            headers.setBearerAuth(token);
        }
        headers.setAccept(List.of(org.springframework.http.MediaType.ALL));
        headers.set("Idempotency-Key", token());
        return http.exchange(url(app, path), method, new HttpEntity<>(body, headers), JsonNode.class);
    }

    private String url(ServletWebServerApplicationContext app, String path) {
        return "http://127.0.0.1:" + app.getWebServer().getPort() + "/api/v1" + path;
    }

    private static String token() {
        return UUID.randomUUID().toString();
    }

    record Driver(String token, String session) {}
    static class SimulatedCrash extends RuntimeException {}
}
