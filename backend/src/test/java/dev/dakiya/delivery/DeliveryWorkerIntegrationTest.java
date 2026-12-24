package dev.dakiya.delivery;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import dev.dakiya.endpoint.EndpointService;
import dev.dakiya.event.EventService;
import dev.dakiya.tenant.ApiKeyService;
import dev.dakiya.worker.DeliveryWorker;
import dev.dakiya.signing.HmacSigner;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.UUID;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;
import static org.junit.jupiter.api.Assertions.*;

@Testcontainers
@SpringBootTest
class DeliveryWorkerIntegrationTest {
    @Container static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");
    @Container static final GenericContainer<?> REDIS = new GenericContainer<>(DockerImageName.parse("redis:7-alpine")).withExposedPorts(6379);

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.data.redis.url", () -> "redis://" + REDIS.getHost() + ":" + REDIS.getMappedPort(6379));
        registry.add("dakiya.encryption-key", () -> Base64.getEncoder().encodeToString(new byte[32]));
        registry.add("dakiya.allow-http-endpoints", () -> true);
        registry.add("dakiya.allow-local-endpoints", () -> true);
        registry.add("dakiya.worker.batch-size", () -> 10);
        registry.add("dakiya.worker.lease-timeout-ms", () -> 5000);
        registry.add("dakiya.worker.max-attempts", () -> 3);
        registry.add("dakiya.worker.retry-base-delay-ms", () -> 20);
        registry.add("dakiya.worker.retry-max-delay-ms", () -> 200);
        registry.add("dakiya.worker.retry-jitter-percent", () -> 0);
    }

    @Autowired ApiKeyService apiKeys;
    @Autowired EndpointService endpoints;
    @Autowired EventService events;
    @Autowired DeliveryQueue queue;
    @Autowired DeliveryWorker worker;
    @Autowired HmacSigner signer;
    @Autowired ObjectMapper mapper;
    @Autowired JdbcTemplate jdbc;
    private final List<HttpServer> servers = new ArrayList<>();

    @AfterEach
    void cleanDatabase() {
        for (HttpServer server : servers) server.stop(0);
        servers.clear();
        jdbc.execute("TRUNCATE delivery_attempts, deliveries, events, endpoint_secrets, endpoints, api_keys, tenants CASCADE");
    }

    @Test
    void successfulDeliveryCompletesAndRecordsOneAttempt() throws Exception {
        Receiver receiver = receiver(200, 0);
        var delivery = createDelivery(receiver.url());

        assertEquals(1, worker.runBatch());
        assertEquals(1, receiver.calls().get());
        assertEquals(delivery.eventId().toString(), receiver.eventId().get());
        assertNotNull(receiver.timestamp().get());
        assertTrue(receiver.signature().get().startsWith("v1="));
        byte[] secret = delivery.signingSecret().getBytes(StandardCharsets.UTF_8);
        assertTrue(signer.verify(secret, receiver.timestamp().get(), receiver.body().get().getBytes(StandardCharsets.UTF_8),
                receiver.signature().get(), Instant.ofEpochSecond(Long.parseLong(receiver.timestamp().get()))));
        assertEquals("SUCCEEDED", deliveryStatus(delivery.deliveryId()));
        assertEquals(1, attemptCount(delivery.deliveryId()));
        assertEquals(200, jdbc.queryForObject("SELECT status_code FROM delivery_attempts WHERE delivery_id = ?", Integer.class, delivery.deliveryId()));
        assertNotNull(jdbc.queryForObject("SELECT finished_at FROM delivery_attempts WHERE delivery_id = ?", java.sql.Timestamp.class, delivery.deliveryId()));
        assertTrue(jdbc.queryForObject("SELECT latency_ms FROM delivery_attempts WHERE delivery_id = ?", Long.class, delivery.deliveryId()) >= 0);
    }

    @Test
    void failingReceiverRetriesWithIncreasingBackoffThenDies() throws Exception {
        Receiver receiver = receiver(503, 0);
        var delivery = createDelivery(receiver.url());
        List<Long> delays = new ArrayList<>();

        for (int attempt = 1; attempt <= 3; attempt++) {
            awaitDeliveryDue(delivery.deliveryId());
            assertEquals(1, worker.runBatch());
            assertEquals(attempt, attemptCount(delivery.deliveryId()));
            if (attempt < 3) {
                assertEquals("RETRY_WAIT", deliveryStatus(delivery.deliveryId()));
                delays.add(jdbc.queryForObject("""
                        SELECT (extract(epoch FROM (d.next_attempt_at - a.finished_at)) * 1000)::bigint
                        FROM deliveries d JOIN delivery_attempts a ON a.delivery_id = d.id AND a.attempt_number = d.attempt_count
                        WHERE d.id = ?
                        """, Long.class, delivery.deliveryId()));
            }
        }

        assertEquals("DEAD", deliveryStatus(delivery.deliveryId()));
        assertEquals(3, receiver.calls().get());
        assertTrue(delays.get(0) > 0);
        assertTrue(delays.get(1) > delays.get(0));
        assertEquals(3, jdbc.queryForObject("SELECT count(*) FROM delivery_attempts WHERE delivery_id = ? AND status_code = 503 AND error_type = 'HTTP_5XX'", Integer.class, delivery.deliveryId()));
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM delivery_attempts WHERE delivery_id = ? AND error_message LIKE '%receiver response body%'", Integer.class, delivery.deliveryId()));
    }

    @Test
    void concurrentWorkersClaimEachDeliveryOnce() throws Exception {
        Receiver receiver = receiver(200, 20);
        var delivery = createDelivery(receiver.url());
        int workerCount = 8;
        ExecutorService callers = Executors.newFixedThreadPool(workerCount);
        try {
            CountDownLatch ready = new CountDownLatch(workerCount);
            CountDownLatch start = new CountDownLatch(1);
            List<Future<Integer>> runs = new ArrayList<>();
            for (int i = 0; i < workerCount; i++) {
                runs.add(callers.submit(() -> {
                    ready.countDown();
                    start.await();
                    return worker.runBatch();
                }));
            }
            assertTrue(ready.await(5, TimeUnit.SECONDS));
            start.countDown();
            int claimed = 0;
            for (Future<Integer> run : runs) claimed += run.get(10, TimeUnit.SECONDS);
            assertEquals(1, claimed);
        } finally {
            callers.shutdownNow();
        }
        assertEquals(1, receiver.calls().get());
        assertEquals(1, attemptCount(delivery.deliveryId()));
    }

    @Test
    void expiredLeaseIsRecoveredAndRetried() throws Exception {
        Receiver receiver = receiver(200, 0);
        var delivery = createDelivery(receiver.url());
        assertEquals(1, queue.claimBatch(1).size());
        jdbc.update("UPDATE deliveries SET lease_until = now() - interval '1 second' WHERE id = ?", delivery.deliveryId());

        assertEquals(1, worker.runBatch());
        assertEquals("SUCCEEDED", deliveryStatus(delivery.deliveryId()));
        assertEquals(2, attemptCount(delivery.deliveryId()));
        assertEquals("WORKER_CRASH", jdbc.queryForObject("SELECT error_type FROM delivery_attempts WHERE delivery_id = ? AND attempt_number = 1", String.class, delivery.deliveryId()));
        assertEquals(200, jdbc.queryForObject("SELECT status_code FROM delivery_attempts WHERE delivery_id = ? AND attempt_number = 2", Integer.class, delivery.deliveryId()));
    }

    private CreatedDelivery createDelivery(String endpointUrl) throws Exception {
        var tenant = apiKeys.createTenant("Worker test");
        var endpoint = endpoints.create(tenant.id(), endpointUrl, "test receiver");
        var accepted = events.accept(tenant.id(), "key-" + System.nanoTime(), "test.event", null, mapper.readTree("{\"value\":1}"));
        UUID deliveryId = jdbc.queryForObject("SELECT id FROM deliveries WHERE event_id = ? AND endpoint_id = ?", UUID.class, accepted.eventId(), endpoint.id());
        return new CreatedDelivery(deliveryId, accepted.eventId(), endpoint.signingSecret());
    }

    private Receiver receiver(int statusCode, long delayMs) throws Exception {
        AtomicInteger calls = new AtomicInteger();
        AtomicReference<String> eventId = new AtomicReference<>();
        AtomicReference<String> timestamp = new AtomicReference<>();
        AtomicReference<String> signature = new AtomicReference<>();
        AtomicReference<String> body = new AtomicReference<>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/hook", exchange -> {
            calls.incrementAndGet();
            eventId.set(exchange.getRequestHeaders().getFirst("Dakiya-Event-Id"));
            timestamp.set(exchange.getRequestHeaders().getFirst("Dakiya-Timestamp"));
            signature.set(exchange.getRequestHeaders().getFirst("Dakiya-Signature"));
            body.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            if (delayMs > 0) {
                try {
                    Thread.sleep(delayMs);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    exchange.close();
                    return;
                }
            }
            byte[] response = "receiver response body".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(statusCode, response.length);
            try (var out = exchange.getResponseBody()) { out.write(response); }
        });
        server.start();
        servers.add(server);
        return new Receiver("http://127.0.0.1:" + server.getAddress().getPort() + "/hook", calls, eventId, timestamp, signature, body);
    }

    private void awaitDeliveryDue(UUID deliveryId) throws Exception {
        java.sql.Timestamp next = jdbc.queryForObject("SELECT next_attempt_at FROM deliveries WHERE id = ?", java.sql.Timestamp.class, deliveryId);
        if (next == null) return;
        long remainingMs = next.getTime() - System.currentTimeMillis();
        if (remainingMs > 0) Thread.sleep(remainingMs + 5);
    }

    private String deliveryStatus(UUID id) {
        return jdbc.queryForObject("SELECT status FROM deliveries WHERE id = ?", String.class, id);
    }

    private int attemptCount(UUID id) {
        return jdbc.queryForObject("SELECT attempt_count FROM deliveries WHERE id = ?", Integer.class, id);
    }

    private record Receiver(String url, AtomicInteger calls, AtomicReference<String> eventId,
            AtomicReference<String> timestamp, AtomicReference<String> signature, AtomicReference<String> body) { }
    private record CreatedDelivery(UUID deliveryId, UUID eventId, String signingSecret) { }
}
