package dev.dakiya;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import dev.dakiya.circuitbreaker.EndpointCircuitBreaker;
import dev.dakiya.endpoint.EndpointService;
import dev.dakiya.event.EventService;
import dev.dakiya.tenant.ApiKeyService;
import dev.dakiya.worker.DeliveryWorker;
import dev.dakiya.worker.AdaptiveConcurrency;
import dev.dakiya.worker.EndpointConcurrencyLeases;
import dev.dakiya.delivery.DeliveryResult;
import dev.dakiya.delivery.DeliveryQueue;
import java.net.InetSocketAddress;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@Testcontainers
@SpringBootTest
@AutoConfigureMockMvc
class StageFourProtectionIntegrationTest {
    @Container static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");
    @Container static final GenericContainer<?> REDIS = new GenericContainer<>(DockerImageName.parse("redis:7-alpine"))
            .withExposedPorts(6379);

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.data.redis.url", () -> "redis://" + REDIS.getHost() + ":" + REDIS.getMappedPort(6379));
        registry.add("dakiya.encryption-key", () -> java.util.Base64.getEncoder().encodeToString(new byte[32]));
        registry.add("dakiya.allow-http-endpoints", () -> true);
        registry.add("dakiya.allow-local-endpoints", () -> true);
        registry.add("dakiya.worker.batch-size", () -> 10);
        registry.add("dakiya.worker.lease-timeout-ms", () -> 5000);
        registry.add("dakiya.worker.max-attempts", () -> 4);
        registry.add("dakiya.worker.retry-base-delay-ms", () -> 10);
        registry.add("dakiya.worker.retry-max-delay-ms", () -> 10);
        registry.add("dakiya.worker.retry-jitter-percent", () -> 0);
        registry.add("dakiya.circuit-breaker.failure-threshold", () -> 2);
        registry.add("dakiya.circuit-breaker.open-duration-ms", () -> 500);
        registry.add("dakiya.circuit-breaker.probe-lease-ms", () -> 5000);
    }

    @Autowired ApiKeyService apiKeys;
    @Autowired EndpointService endpoints;
    @Autowired EventService events;
    @Autowired DeliveryWorker worker;
    @Autowired AdaptiveConcurrency adaptive;
    @Autowired EndpointConcurrencyLeases concurrencyLeases;
    @Autowired DeliveryQueue queue;
    @Autowired EndpointCircuitBreaker breaker;
    @Autowired ObjectMapper mapper;
    @Autowired JdbcTemplate jdbc;
    @Autowired MockMvc mvc;
    private final List<HttpServer> servers = new ArrayList<>();
    private final List<ExecutorService> receiverExecutors = new ArrayList<>();

    @AfterEach
    void cleanDatabase() {
        for (HttpServer server : servers) server.stop(0);
        servers.clear();
        for (ExecutorService executor : receiverExecutors) executor.shutdownNow();
        receiverExecutors.clear();
        jdbc.execute("TRUNCATE delivery_attempts, deliveries, events, endpoint_circuit_breakers, endpoint_secrets, endpoints, api_keys, tenants CASCADE");
    }

    @Test
    void breakerOpensProbesAndClosesOnSuccessWithoutCountingOpenDelay() throws Exception {
        Receiver receiver = receiver(503, 0);
        var tenant = apiKeys.createTenant("Breaker tenant");
        var endpoint = endpoint(tenant.id(), receiver.url(), 20, 100);
        UUID deliveryId = createDelivery(tenant.id(), endpoint.id(), "breaker-event", null);

        assertEquals(1, runConcurrentWorkerBatches(2));
        awaitDue(deliveryId);
        assertEquals(1, worker.runBatch());
        assertEquals("OPEN", breaker.health(tenant.id(), endpoint.id()).state());
        assertEquals(2, attemptCount(deliveryId));
        UUID waitingDelivery = createDelivery(tenant.id(), endpoint.id(), "waiting-behind-breaker", null);

        awaitDue(deliveryId);
        assertEquals(2, worker.runBatch());
        assertEquals(2, attemptCount(deliveryId), "Open-circuit deferral must not consume an attempt");
        assertEquals(0, attemptCount(waitingDelivery), "Open-circuit deferral must not create an attempt");
        assertEquals(2, receiver.calls().get());

        Instant openUntil = jdbc.queryForObject("SELECT opened_until FROM endpoint_circuit_breakers WHERE endpoint_id = ?", java.sql.Timestamp.class, endpoint.id()).toInstant();
        sleepUntil(openUntil);
        receiver.status().set(204);
        receiver.delayMs().set(250);
        awaitDue(deliveryId);
        ExecutorService probeWorker = Executors.newSingleThreadExecutor();
        try {
            Future<Integer> probe = probeWorker.submit(worker::runBatch);
            awaitCalls(receiver, 3);
            assertEquals("HALF_OPEN", breaker.health(tenant.id(), endpoint.id()).state());
            assertEquals(2, probe.get(5, TimeUnit.SECONDS));
        } finally {
            probeWorker.shutdownNow();
        }
        assertEquals("CLOSED", breaker.health(tenant.id(), endpoint.id()).state());
        assertEquals(3L, jdbc.queryForObject("SELECT sum(attempt_count) FROM deliveries", Long.class),
                "Only one delivery may consume an attempt for the half-open probe");
        assertEquals(3, receiver.calls().get());
        awaitDue(waitingDelivery);
        awaitDue(deliveryId);
        assertEquals(1, worker.runBatch());
        assertEquals(4, receiver.calls().get());
    }

    @Test
    void redisBucketIsAtomicAcrossConcurrentWorkersAndDeferralsKeepAttemptCount() throws Exception {
        Receiver receiver = receiver(204, 50);
        var tenant = apiKeys.createTenant("Rate tenant");
        var endpoint = endpoint(tenant.id(), receiver.url(), 1, 0.0001);
        List<UUID> deliveries = new ArrayList<>();
        for (int i = 0; i < 4; i++) deliveries.add(createDelivery(tenant.id(), endpoint.id(), "rate-" + i, "key-" + i));

        int workers = 4;
        ExecutorService callers = Executors.newFixedThreadPool(workers);
        try {
            CountDownLatch ready = new CountDownLatch(workers);
            CountDownLatch start = new CountDownLatch(1);
            List<Future<Integer>> runs = new ArrayList<>();
            for (int i = 0; i < workers; i++) runs.add(callers.submit(() -> {
                ready.countDown();
                start.await();
                return worker.runBatch();
            }));
            assertTrue(ready.await(5, TimeUnit.SECONDS));
            start.countDown();
            for (Future<Integer> run : runs) run.get(10, TimeUnit.SECONDS);
        } finally {
            callers.shutdownNow();
        }

        assertEquals(1, receiver.calls().get());
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM delivery_attempts", Integer.class));
        assertEquals(1L, jdbc.queryForObject("SELECT sum(attempt_count) FROM deliveries", Long.class));
        assertEquals(3, jdbc.queryForObject("SELECT count(*) FROM deliveries WHERE status = 'PENDING' AND attempt_count = 0", Integer.class));
    }

    @Test
    void sameOrderingKeyWaitsForEarlierDeliveryWhileDifferentKeysRunInParallel() throws Exception {
        Receiver receiver = receiver(204, 100);
        var tenant = apiKeys.createTenant("Ordering tenant");
        var endpoint = endpoint(tenant.id(), receiver.url(), 20, 100);
        UUID first = createDelivery(tenant.id(), endpoint.id(), "ordered-first", "account-1");
        Thread.sleep(3);
        UUID second = createDelivery(tenant.id(), endpoint.id(), "ordered-second", "account-1");

        ExecutorService firstWorker = Executors.newSingleThreadExecutor();
        try {
            Future<Integer> firstRun = firstWorker.submit(worker::runBatch);
            awaitCalls(receiver, 1);
            assertEquals(0, worker.runBatch(), "A second worker must leave the later same-key event queued");
            assertEquals(1, firstRun.get(5, TimeUnit.SECONDS));
        } finally {
            firstWorker.shutdownNow();
        }
        assertEquals(List.of(eventId(first).toString()), List.copyOf(receiver.eventIds()));
        assertEquals(0, attemptCount(second));
        assertEquals("PENDING", deliveryStatus(second));
        assertEquals(1, worker.runBatch());
        assertEquals(List.of(eventId(first).toString(), eventId(second).toString()), List.copyOf(receiver.eventIds()));

        receiver.eventIds().clear();
        createDelivery(tenant.id(), endpoint.id(), "parallel-one", "account-2");
        createDelivery(tenant.id(), endpoint.id(), "parallel-two", "account-3");
        assertEquals(2, worker.runBatch());
        assertTrue(receiver.maxActive().get() >= 2, "Different ordering keys should be delivered concurrently");
    }

    @Test
    void breakerStateIsSharedAndTenantHealthLookupHidesOtherTenants() throws Exception {
        Receiver receiver = receiver(204, 0);
        var tenantA = apiKeys.createTenant("Health owner");
        var tenantB = apiKeys.createTenant("Other tenant");
        var endpoint = endpoint(tenantA.id(), receiver.url(), 10, 10);
        EndpointCircuitBreaker restartedComponent = new EndpointCircuitBreaker(jdbc, 2, 500, 5000);

        EndpointCircuitBreaker.Permit first = restartedComponent.acquire(endpoint.id());
        restartedComponent.record(endpoint.id(), first, false);
        EndpointCircuitBreaker.Permit second = restartedComponent.acquire(endpoint.id());
        restartedComponent.record(endpoint.id(), second, false);
        EndpointCircuitBreaker newWorkerComponent = new EndpointCircuitBreaker(jdbc, 2, 500, 5000);
        assertFalse(newWorkerComponent.acquire(endpoint.id()).allowed());
        assertEquals("OPEN", newWorkerComponent.health(tenantA.id(), endpoint.id()).state());

        mvc.perform(get("/api/endpoints/{id}/health", endpoint.id())
                        .header("Authorization", "Bearer " + tenantB.apiKey()))
                .andExpect(status().isNotFound());
        mvc.perform(get("/api/endpoints/{id}/health", endpoint.id())
                        .header("Authorization", "Bearer " + tenantA.apiKey()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("OPEN"));
    }

    @Test
    void adaptiveLimitGrowsHalvesAndConcurrencyLeaseExpires() throws Exception {
        Receiver receiver = receiver(204, 0);
        var tenant = apiKeys.createTenant("AIMD tenant");
        var endpoint = endpoint(tenant.id(), receiver.url(), 20, 100);
        jdbc.update("UPDATE endpoints SET concurrency_limit = 1 WHERE id = ?", endpoint.id());
        for (int i = 0; i < 10; i++) adaptive.record(endpoint.id(), new DeliveryResult(204, 1, null, null, null));
        assertEquals(2, breaker.health(tenant.id(), endpoint.id()).concurrencyLimit());
        adaptive.record(endpoint.id(), new DeliveryResult(503, 1, "HTTP_5XX", "failed", null));
        assertEquals(1, breaker.health(tenant.id(), endpoint.id()).concurrencyLimit());

        UUID firstDelivery = UUID.randomUUID();
        UUID secondDelivery = UUID.randomUUID();
        assertTrue(concurrencyLeases.acquire(endpoint.id(), firstDelivery, 1, 60));
        assertFalse(concurrencyLeases.acquire(endpoint.id(), secondDelivery, 1, 60));
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
        boolean acquired = false;
        while (!acquired && System.nanoTime() < deadline) {
            acquired = concurrencyLeases.acquire(endpoint.id(), secondDelivery, 1, 60);
            if (!acquired) Thread.sleep(5);
        }
        assertTrue(acquired);
        concurrencyLeases.release(endpoint.id(), secondDelivery);
    }

    @Test
    void largeTenantBacklogDoesNotStarveSmallTenantAndCapHoldsAcrossClaims() throws Exception {
        Receiver receiver = receiver(204, 0);
        var tenantA = apiKeys.createTenant("Large backlog");
        var tenantB = apiKeys.createTenant("Small backlog");
        var endpointA = endpoint(tenantA.id(), receiver.url(), 100, 1000);
        var endpointB = endpoint(tenantB.id(), receiver.url(), 100, 1000);
        jdbc.update("UPDATE tenants SET max_in_flight = 3 WHERE id = ?", tenantA.id());
        jdbc.update("UPDATE tenants SET scheduler_weight = 3 WHERE id = ?", tenantB.id());
        jdbc.update("""
                INSERT INTO events (id, tenant_id, idempotency_key, event_type, ordering_key, payload)
                SELECT gen_random_uuid(), ?, 'bulk-a-' || n, 'test.event', NULL, '{}'::jsonb FROM generate_series(1, 10000) n
                """, tenantA.id());
        jdbc.update("""
                INSERT INTO deliveries (id, event_id, endpoint_id, status, attempt_count)
                SELECT gen_random_uuid(), e.id, ?, 'PENDING', 0 FROM events e WHERE e.tenant_id = ?
                """, endpointA.id(), tenantA.id());
        jdbc.update("""
                INSERT INTO events (id, tenant_id, idempotency_key, event_type, ordering_key, payload)
                SELECT gen_random_uuid(), ?, 'bulk-b-' || n, 'test.event', NULL, '{}'::jsonb FROM generate_series(1, 10) n
                """, tenantB.id());
        jdbc.update("""
                INSERT INTO deliveries (id, event_id, endpoint_id, status, attempt_count)
                SELECT gen_random_uuid(), e.id, ?, 'PENDING', 0 FROM events e WHERE e.tenant_id = ?
                """, endpointB.id(), tenantB.id());

        ExecutorService workers = Executors.newFixedThreadPool(4);
        try {
            CountDownLatch ready = new CountDownLatch(4);
            CountDownLatch start = new CountDownLatch(1);
            List<Future<Integer>> claims = new ArrayList<>();
            for (int i = 0; i < 4; i++) claims.add(workers.submit(() -> {
                ready.countDown(); start.await(); return queue.claimBatch(4).size();
            }));
            assertTrue(ready.await(5, TimeUnit.SECONDS)); start.countDown();
            int total = 0;
            for (Future<Integer> claim : claims) total += claim.get(10, TimeUnit.SECONDS);
            assertTrue(total > 0);
        } finally { workers.shutdownNow(); }
        assertTrue(jdbc.queryForObject("SELECT count(*) FROM deliveries d JOIN events e ON e.id=d.event_id WHERE e.tenant_id=? AND d.status='PROCESSING'", Integer.class, tenantA.id()) <= 3);
        assertTrue(jdbc.queryForObject("SELECT count(*) FROM deliveries d JOIN events e ON e.id=d.event_id WHERE e.tenant_id=? AND d.status='PROCESSING'", Integer.class, tenantB.id()) > 0);
    }

    @Test
    void healthyReceiverGrowsAndFailingReceiverShrinksConcurrency() throws Exception {
        Receiver receiver = receiver(204, 0);
        var tenant = apiKeys.createTenant("AIMD receiver tenant");
        var endpoint = endpoint(tenant.id(), receiver.url(), 100, 1000);
        jdbc.update("UPDATE endpoints SET concurrency_limit = 10 WHERE id = ?", endpoint.id());
        for (int i = 0; i < 10; i++) createDelivery(tenant.id(), endpoint.id(), "healthy-" + i, null);

        assertEquals(10, worker.runBatch());
        assertEquals(11, breaker.health(tenant.id(), endpoint.id()).concurrencyLimit());

        receiver.status().set(503);
        UUID failingDelivery = createDelivery(tenant.id(), endpoint.id(), "failing-after-growth", null);
        assertEquals(1, worker.runBatch());
        assertEquals(5, breaker.health(tenant.id(), endpoint.id()).concurrencyLimit());
        assertEquals("RETRY_WAIT", deliveryStatus(failingDelivery));
    }

    @Test
    void retryAfterSecondsAndHttpDateDelayWithoutSpendingRetryBudget() throws Exception {
        var tenant = apiKeys.createTenant("Retry after tenant");
        AtomicInteger call = new AtomicInteger();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        ExecutorService receiverExecutor = Executors.newVirtualThreadPerTaskExecutor();
        server.setExecutor(receiverExecutor);
        server.createContext("/hook", exchange -> {
            exchange.getRequestBody().readAllBytes();
            int n = call.incrementAndGet();
            exchange.getResponseHeaders().add("Retry-After", n == 1 ? "120" : "Wed, 21 Oct 2037 07:28:00 GMT");
            exchange.sendResponseHeaders(429, -1);
            exchange.close();
        });
        server.start();
        servers.add(server);
        receiverExecutors.add(receiverExecutor);
        var endpoint = endpoint(tenant.id(), "http://127.0.0.1:" + server.getAddress().getPort() + "/hook", 100, 1000);
        UUID deliveryId = createDelivery(tenant.id(), endpoint.id(), "retry-after-seconds", null);

        assertEquals(1, worker.runBatch());
        assertEquals(1, jdbc.queryForObject("SELECT attempt_count FROM deliveries WHERE id = ?", Integer.class, deliveryId));
        assertEquals(0, jdbc.queryForObject("SELECT retry_count FROM deliveries WHERE id = ?", Integer.class, deliveryId));
        Instant secondsDue = jdbc.queryForObject("SELECT next_attempt_at FROM deliveries WHERE id = ?", java.sql.Timestamp.class, deliveryId).toInstant();
        assertTrue(secondsDue.isAfter(Instant.now().plusSeconds(100)));

        jdbc.update("UPDATE deliveries SET status = 'PENDING', next_attempt_at = now() WHERE id = ?", deliveryId);
        assertEquals(1, worker.runBatch());
        assertEquals(2, jdbc.queryForObject("SELECT attempt_count FROM deliveries WHERE id = ?", Integer.class, deliveryId));
        assertEquals(0, jdbc.queryForObject("SELECT retry_count FROM deliveries WHERE id = ?", Integer.class, deliveryId));
        Instant dateDue = jdbc.queryForObject("SELECT next_attempt_at FROM deliveries WHERE id = ?", java.sql.Timestamp.class, deliveryId).toInstant();
        assertEquals(Instant.parse("2037-10-21T07:28:00Z"), dateDue);
    }

    private EndpointService.Created endpoint(UUID tenantId, String url, int capacity, double refill) {
        return endpoints.create(tenantId, url, "Stage 4 receiver", capacity, refill);
    }

    private UUID createDelivery(UUID tenantId, UUID endpointId, String key, String orderingKey) throws Exception {
        var event = events.accept(tenantId, key, "test.event", orderingKey, mapper.readTree("{\"key\":\"" + key + "\"}"));
        return jdbc.queryForObject("SELECT id FROM deliveries WHERE event_id = ? AND endpoint_id = ?", UUID.class, event.eventId(), endpointId);
    }

    private Receiver receiver(int statusCode, long delayMs) throws Exception {
        AtomicInteger status = new AtomicInteger(statusCode);
        AtomicInteger receiverDelay = new AtomicInteger((int) delayMs);
        AtomicInteger calls = new AtomicInteger();
        AtomicInteger active = new AtomicInteger();
        AtomicInteger maxActive = new AtomicInteger();
        ConcurrentLinkedQueue<String> eventIds = new ConcurrentLinkedQueue<>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        ExecutorService receiverExecutor = Executors.newVirtualThreadPerTaskExecutor();
        server.setExecutor(receiverExecutor);
        server.createContext("/hook", exchange -> {
            calls.incrementAndGet();
            eventIds.add(exchange.getRequestHeaders().getFirst("Dakiya-Event-Id"));
            int current = active.incrementAndGet();
            maxActive.accumulateAndGet(current, Math::max);
            exchange.getRequestBody().readAllBytes();
            try {
                if (receiverDelay.get() > 0) Thread.sleep(receiverDelay.get());
                exchange.sendResponseHeaders(status.get(), -1);
                exchange.getResponseBody().close();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                exchange.close();
            } finally {
                active.decrementAndGet();
            }
        });
        server.start();
        servers.add(server);
        receiverExecutors.add(receiverExecutor);
        return new Receiver("http://127.0.0.1:" + server.getAddress().getPort() + "/hook", status, receiverDelay, calls, active, maxActive, eventIds);
    }

    private void awaitCalls(Receiver receiver, int expected) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (receiver.calls().get() < expected && System.nanoTime() < deadline) Thread.sleep(5);
        assertEquals(expected, receiver.calls().get());
    }

    private int runConcurrentWorkerBatches(int workerCount) throws Exception {
        ExecutorService callers = Executors.newFixedThreadPool(workerCount);
        try {
            CountDownLatch ready = new CountDownLatch(workerCount);
            CountDownLatch start = new CountDownLatch(1);
            List<Future<Integer>> runs = new ArrayList<>();
            for (int i = 0; i < workerCount; i++) runs.add(callers.submit(() -> {
                ready.countDown();
                start.await();
                return worker.runBatch();
            }));
            assertTrue(ready.await(5, TimeUnit.SECONDS));
            start.countDown();
            int claimed = 0;
            for (Future<Integer> run : runs) claimed += run.get(10, TimeUnit.SECONDS);
            return claimed;
        } finally {
            callers.shutdownNow();
        }
    }

    private void awaitDue(UUID deliveryId) throws Exception {
        java.sql.Timestamp next = jdbc.queryForObject("SELECT next_attempt_at FROM deliveries WHERE id = ?", java.sql.Timestamp.class, deliveryId);
        if (next != null) sleepUntil(next.toInstant());
    }

    private void sleepUntil(Instant due) throws Exception {
        long wait = due.toEpochMilli() - System.currentTimeMillis();
        if (wait > 0) Thread.sleep(wait + 5);
    }

    private int attemptCount(UUID deliveryId) {
        return jdbc.queryForObject("SELECT attempt_count FROM deliveries WHERE id = ?", Integer.class, deliveryId);
    }

    private UUID eventId(UUID deliveryId) {
        return jdbc.queryForObject("SELECT event_id FROM deliveries WHERE id = ?", UUID.class, deliveryId);
    }

    private String deliveryStatus(UUID deliveryId) {
        return jdbc.queryForObject("SELECT status FROM deliveries WHERE id = ?", String.class, deliveryId);
    }

    private record Receiver(String url, AtomicInteger status, AtomicInteger delayMs, AtomicInteger calls, AtomicInteger active,
            AtomicInteger maxActive, ConcurrentLinkedQueue<String> eventIds) { }
}
