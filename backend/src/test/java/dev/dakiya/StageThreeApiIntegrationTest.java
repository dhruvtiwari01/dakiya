package dev.dakiya;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import dev.dakiya.worker.DeliveryWorker;
import dev.dakiya.endpoint.EndpointService;
import dev.dakiya.event.EventService;
import dev.dakiya.signing.HmacSigner;
import dev.dakiya.tenant.ApiKeyService;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@Testcontainers
@SpringBootTest
@AutoConfigureMockMvc
class StageThreeApiIntegrationTest {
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
        registry.add("dakiya.replay.cooldown-seconds", () -> 60);
        registry.add("dakiya.replay.max-batch-size", () -> 2);
        registry.add("dakiya.dry-run.max-per-minute", () -> 2);
        registry.add("dakiya.worker.batch-size", () -> 10);
        registry.add("dakiya.worker.lease-timeout-ms", () -> 5000);
    }

    @Autowired ApiKeyService apiKeys;
    @Autowired EndpointService endpoints;
    @Autowired EventService events;
    @Autowired DeliveryWorker worker;
    @Autowired JdbcTemplate jdbc;
    @Autowired StringRedisTemplate redis;
    @Autowired ObjectMapper mapper;
    @Autowired HmacSigner signer;
    @Autowired MockMvc mvc;
    private final List<HttpServer> servers = new ArrayList<>();

    @AfterEach
    void cleanDatabase() {
        for (HttpServer server : servers) server.stop(0);
        servers.clear();
        jdbc.execute("TRUNCATE delivery_attempts, deliveries, events, endpoint_secrets, endpoints, api_keys, tenants CASCADE");
    }

    @Test
    void tenantCannotViewOrReplayAnotherTenantsDelivery() throws Exception {
        var tenantA = apiKeys.createTenant("Tenant A");
        var tenantB = apiKeys.createTenant("Tenant B");
        var receiver = startReceiver();
        UUID deliveryB = createDeadDelivery(tenantB.id(), receiver.url(), "tenant-b.event").deliveryId();
        var eventB = jdbc.queryForObject("SELECT event_id FROM deliveries WHERE id = ?", UUID.class, deliveryB);
        var endpointB = jdbc.queryForObject("SELECT endpoint_id FROM deliveries WHERE id = ?", UUID.class, deliveryB);

        mvc.perform(get("/api/deliveries/{id}", deliveryB).header("Authorization", bearer(tenantA.apiKey())))
                .andExpect(status().isNotFound());
        mvc.perform(post("/api/deliveries/{id}/replay", deliveryB).header("Authorization", bearer(tenantA.apiKey())))
                .andExpect(status().isNotFound());
        mvc.perform(get("/api/events/{id}/deliveries", eventB).header("Authorization", bearer(tenantA.apiKey())))
                .andExpect(status().isNotFound());
        mvc.perform(get("/api/endpoints/{id}/deliveries", endpointB).header("Authorization", bearer(tenantA.apiKey())))
                .andExpect(status().isNotFound());
        assertEquals(0, countReplayChildren(deliveryB));
    }

    @Test
    void deadDeliveryCanBeReplayedAndDeliveredWithAttemptLogs() throws Exception {
        var tenant = apiKeys.createTenant("Replay tenant");
        var receiver = startReceiver();
        DeadDelivery source = createDeadDelivery(tenant.id(), receiver.url(), "payment.failed");

        String response = mvc.perform(post("/api/deliveries/{id}/replay", source.deliveryId())
                        .header("Authorization", bearer(tenant.apiKey())))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.queued").value(true))
                .andExpect(jsonPath("$.replayedFrom").value(source.deliveryId().toString()))
                .andReturn().getResponse().getContentAsString();
        UUID replayId = UUID.fromString(mapper.readTree(response).get("deliveryId").asText());

        assertEquals(source.deliveryId(), jdbc.queryForObject("SELECT replayed_from FROM deliveries WHERE id = ?", UUID.class, replayId));
        assertEquals(1, worker.runBatch());
        assertEquals("SUCCEEDED", jdbc.queryForObject("SELECT status FROM deliveries WHERE id = ?", String.class, replayId));
        assertEquals(1, receiver.calls().get());

        mvc.perform(get("/api/deliveries/{id}", replayId).header("Authorization", bearer(tenant.apiKey())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.attempts[0].statusCode").value(204))
                .andExpect(jsonPath("$.attempts[0].latencyMs").isNumber());
        mvc.perform(get("/api/deliveries/{id}", source.deliveryId()).header("Authorization", bearer(tenant.apiKey())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.attempts[0].statusCode").value(500))
                .andExpect(jsonPath("$.attempts[0].errorType").value("HTTP_5XX"));
        mvc.perform(get("/api/deliveries/dead-letters").header("Authorization", bearer(tenant.apiKey())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].id").value(source.deliveryId().toString()));
    }

    @Test
    void doubleReplayReturnsSameQueuedDeliveryWithoutDuplicate() throws Exception {
        var tenant = apiKeys.createTenant("Duplicate replay tenant");
        var receiver = startReceiver();
        DeadDelivery source = createDeadDelivery(tenant.id(), receiver.url(), "replay.test");
        String auth = bearer(tenant.apiKey());

        String firstBody = mvc.perform(post("/api/deliveries/{id}/replay", source.deliveryId()).header("Authorization", auth))
                .andExpect(status().isAccepted()).andReturn().getResponse().getContentAsString();
        String secondBody = mvc.perform(post("/api/deliveries/{id}/replay", source.deliveryId()).header("Authorization", auth))
                .andExpect(status().isAccepted()).andExpect(jsonPath("$.queued").value(false))
                .andReturn().getResponse().getContentAsString();
        assertEquals(mapper.readTree(firstBody).get("deliveryId").asText(), mapper.readTree(secondBody).get("deliveryId").asText());
        assertEquals(1, countReplayChildren(source.deliveryId()));
    }

    @Test
    void bulkReplayFiltersTenantAndRespectsConfiguredMaximum() throws Exception {
        var tenant = apiKeys.createTenant("Bulk replay tenant");
        var receiver = startReceiver();
        var endpoint = endpoints.create(tenant.id(), receiver.url(), "Bulk replay receiver");
        DeadDelivery first = createDeadDelivery(tenant.id(), endpoint.id(), "invoice.issued");
        createDeadDelivery(tenant.id(), endpoint.id(), "invoice.issued");
        createDeadDelivery(tenant.id(), endpoint.id(), "invoice.issued");
        Instant from = Instant.now().minusSeconds(60);
        Instant to = Instant.now().plusSeconds(60);
        String auth = bearer(tenant.apiKey());
        var tooMany = new dev.dakiya.delivery.BulkReplayRequest("invoice.issued", first.endpointId(), from, to, "DEAD", 3);

        mvc.perform(post("/api/deliveries/replay").header("Authorization", auth)
                        .contentType("application/json").content(mapper.writeValueAsBytes(tooMany)))
                .andExpect(status().isBadRequest());
        assertEquals(0, countReplayChildren(first.deliveryId()));

        var bounded = new dev.dakiya.delivery.BulkReplayRequest("invoice.issued", first.endpointId(), from, to, "DEAD", 2);
        mvc.perform(post("/api/deliveries/replay").header("Authorization", auth)
                        .contentType("application/json").content(mapper.writeValueAsBytes(bounded)))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.queued").value(2));
        assertEquals(2, jdbc.queryForObject("SELECT count(*) FROM deliveries WHERE replayed_from IS NOT NULL", Integer.class));
        mvc.perform(get("/api/events/{id}/deliveries", first.eventId()).header("Authorization", auth)
                        .param("status", "DEAD").param("size", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(1))
                .andExpect(jsonPath("$.content[0].status").value("DEAD"));
        mvc.perform(get("/api/endpoints/{id}/deliveries", first.endpointId()).header("Authorization", auth)
                        .param("status", "DEAD").param("page", "0").param("size", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(1))
                .andExpect(jsonPath("$.content[0].status").value("DEAD"));
    }

    @Test
    void rotatedSecretsAreBothSentDuringOverlapAndEarlyRetirementStopsOldSignature() throws Exception {
        var tenant = apiKeys.createTenant("Secret rotation tenant");
        var otherTenant = apiKeys.createTenant("Secret rotation outsider");
        AtomicInteger calls = new AtomicInteger();
        AtomicReference<String> signature = new AtomicReference<>();
        AtomicReference<String> timestamp = new AtomicReference<>();
        AtomicReference<String> body = new AtomicReference<>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/rotate", exchange -> {
            calls.incrementAndGet();
            signature.set(exchange.getRequestHeaders().getFirst("Dakiya-Signature"));
            timestamp.set(exchange.getRequestHeaders().getFirst("Dakiya-Timestamp"));
            body.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            exchange.sendResponseHeaders(204, -1);
            exchange.close();
        });
        server.start();
        servers.add(server);
        var endpoint = endpoints.create(tenant.id(), "http://127.0.0.1:" + server.getAddress().getPort() + "/rotate", "rotation test");
        UUID oldSecretId = jdbc.queryForObject("SELECT id FROM endpoint_secrets WHERE endpoint_id = ?", UUID.class, endpoint.id());
        mvc.perform(post("/api/endpoints/{id}/secrets/rotate", endpoint.id())
                        .header("Authorization", bearer(otherTenant.apiKey())))
                .andExpect(status().isNotFound());
        String rotationJson = mvc.perform(post("/api/endpoints/{id}/secrets/rotate", endpoint.id())
                        .header("Authorization", bearer(tenant.apiKey())))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        String rotatedSecret = mapper.readTree(rotationJson).get("signingSecret").asText();
        var firstEvent = events.accept(tenant.id(), "rotate-overlap", "rotation.event", null, mapper.readTree("{\"phase\":1}"));

        assertEquals(1, worker.runBatch());
        assertEquals(2, signature.get().split(",").length);
        assertTrue(signer.verify(rotatedSecret.getBytes(StandardCharsets.UTF_8), timestamp.get(), body.get().getBytes(StandardCharsets.UTF_8), signature.get(), Instant.ofEpochSecond(Long.parseLong(timestamp.get()))));
        assertTrue(signer.verify(endpoint.signingSecret().getBytes(StandardCharsets.UTF_8), timestamp.get(), body.get().getBytes(StandardCharsets.UTF_8), signature.get(), Instant.ofEpochSecond(Long.parseLong(timestamp.get()))));

        String metadata = mvc.perform(get("/api/endpoints/{id}/secrets", endpoint.id()).header("Authorization", bearer(tenant.apiKey())))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertFalse(metadata.contains(endpoint.signingSecret()));
        assertFalse(metadata.contains(rotatedSecret));
        mvc.perform(get("/api/endpoints/{id}/secrets", endpoint.id()).header("Authorization", bearer(otherTenant.apiKey())))
                .andExpect(status().isNotFound());
        mvc.perform(post("/api/endpoints/{id}/secrets/{secretId}/retire", endpoint.id(), oldSecretId)
                        .header("Authorization", bearer(otherTenant.apiKey())))
                .andExpect(status().isNotFound());
        mvc.perform(post("/api/endpoints/{id}/secrets/{secretId}/retire", endpoint.id(), oldSecretId)
                        .header("Authorization", bearer(tenant.apiKey())))
                .andExpect(status().isNoContent());

        events.accept(tenant.id(), "rotate-retired", "rotation.event", null, mapper.readTree("{\"phase\":2}"));
        assertEquals(1, worker.runBatch());
        assertEquals(1, signature.get().split(",").length);
        assertFalse(signer.verify(endpoint.signingSecret().getBytes(StandardCharsets.UTF_8), timestamp.get(), body.get().getBytes(StandardCharsets.UTF_8), signature.get(), Instant.ofEpochSecond(Long.parseLong(timestamp.get()))));
    }

    @Test
    void poisonEventsQuarantinePauseReleaseAndDiscardTenantScoped() throws Exception {
        var tenant = apiKeys.createTenant("Poison owner");
        var otherTenant = apiKeys.createTenant("Poison outsider");
        var receiver = statusReceiver(400);
        var endpointOne = endpoints.create(tenant.id(), receiver.url(), "poison one");
        var endpointTwo = endpoints.create(tenant.id(), receiver.url(), "poison two");
        var event = events.accept(tenant.id(), "poison-quarantine", "payload.invalid", null, mapper.readTree("{\"bad\":true}"));

        assertEquals(2, worker.runBatch());
        assertNotNull(jdbc.queryForObject("SELECT quarantined_at FROM events WHERE id = ?", java.sql.Timestamp.class, event.eventId()));
        assertEquals(2, jdbc.queryForObject("SELECT count(*) FROM deliveries WHERE event_id = ? AND status = 'PAUSED'", Integer.class, event.eventId()));
        assertEquals(2, jdbc.queryForObject("SELECT count(*) FROM delivery_attempts a JOIN deliveries d ON d.id = a.delivery_id WHERE d.event_id = ? AND a.failure_category = 'HTTP_4XX'", Integer.class, event.eventId()));
        mvc.perform(get("/api/events/quarantined").header("Authorization", bearer(tenant.apiKey())))
                .andExpect(status().isOk()).andExpect(jsonPath("$[0].reason").value("PAYLOAD_REJECTED_BY_ENDPOINTS"));
        mvc.perform(get("/api/events/quarantined").header("Authorization", bearer(otherTenant.apiKey())))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()", org.hamcrest.Matchers.is(0)));
        mvc.perform(post("/api/events/quarantined/{id}/release", event.eventId()).header("Authorization", bearer(otherTenant.apiKey())))
                .andExpect(status().isNotFound());
        mvc.perform(post("/api/events/quarantined/{id}/release", event.eventId()).header("Authorization", bearer(tenant.apiKey())))
                .andExpect(status().isOk()).andExpect(jsonPath("$.deliveriesChanged").value(2));
        assertEquals(2, jdbc.queryForObject("SELECT count(*) FROM deliveries WHERE event_id = ? AND status = 'PENDING' AND attempt_count = 0 AND retry_count = 0", Integer.class, event.eventId()));

        jdbc.update("UPDATE events SET quarantined_at = now(), quarantine_reason = 'TEST' WHERE id = ?", event.eventId());
        jdbc.update("UPDATE deliveries SET status = 'PAUSED' WHERE event_id = ?", event.eventId());
        mvc.perform(post("/api/events/quarantined/{id}/discard", event.eventId()).header("Authorization", bearer(tenant.apiKey())))
                .andExpect(status().isOk()).andExpect(jsonPath("$.deliveriesChanged").value(2));
        assertEquals(2, jdbc.queryForObject("SELECT count(*) FROM deliveries WHERE event_id = ? AND status = 'CANCELLED'", Integer.class, event.eventId()));
    }

    @Test
    void dryRunSignsToLocalReceiverAndLeavesRealDeliveryStateUntouched() throws Exception {
        var tenant = apiKeys.createTenant("Dry run tenant");
        AtomicReference<String> dryHeader = new AtomicReference<>();
        AtomicReference<String> signature = new AtomicReference<>();
        AtomicReference<String> timestamp = new AtomicReference<>();
        AtomicReference<String> receivedBody = new AtomicReference<>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/dry", exchange -> {
            dryHeader.set(exchange.getRequestHeaders().getFirst("Dakiya-Dry-Run"));
            signature.set(exchange.getRequestHeaders().getFirst("Dakiya-Signature"));
            timestamp.set(exchange.getRequestHeaders().getFirst("Dakiya-Timestamp"));
            receivedBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            exchange.sendResponseHeaders(204, -1);
            exchange.close();
        });
        server.start();
        servers.add(server);
        var endpoint = endpoints.create(tenant.id(), "http://127.0.0.1:" + server.getAddress().getPort() + "/dry", "dry run source");
        var event = events.accept(tenant.id(), "dry-run-source", "dry.event", null, mapper.readTree("{\"dry\":true}"));
        UUID deliveryId = jdbc.queryForObject("SELECT id FROM deliveries WHERE event_id = ?", UUID.class, event.eventId());
        int attemptsBefore = jdbc.queryForObject("SELECT count(*) FROM delivery_attempts WHERE delivery_id = ?", Integer.class, deliveryId);
        int breakerRowsBefore = jdbc.queryForObject("SELECT count(*) FROM endpoint_circuit_breakers WHERE endpoint_id = ?", Integer.class, endpoint.id());
        String endpointRateKey = "dakiya:rate-limit:endpoint:" + endpoint.id();

        String response = mvc.perform(post("/api/dry-runs").header("Authorization", bearer(tenant.apiKey()))
                        .contentType("application/json").content(mapper.writeValueAsBytes(
                                new dev.dakiya.delivery.DryRunController.Request("http://127.0.0.1:" + server.getAddress().getPort() + "/dry",
                                        List.of(event.eventId()), null, null, null))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.results[0].statusCode").value(204))
                .andReturn().getResponse().getContentAsString();
        String drySecret = mapper.readTree(response).get("dryRunSecret").asText();
        assertEquals("true", dryHeader.get());
        assertTrue(signer.verify(drySecret.getBytes(StandardCharsets.UTF_8), timestamp.get(), receivedBody.get().getBytes(StandardCharsets.UTF_8), signature.get(), Instant.ofEpochSecond(Long.parseLong(timestamp.get()))));
        assertEquals("PENDING", jdbc.queryForObject("SELECT status FROM deliveries WHERE id = ?", String.class, deliveryId));
        assertEquals(0, jdbc.queryForObject("SELECT attempt_count FROM deliveries WHERE id = ?", Integer.class, deliveryId));
        assertEquals(attemptsBefore, jdbc.queryForObject("SELECT count(*) FROM delivery_attempts WHERE delivery_id = ?", Integer.class, deliveryId));
        assertEquals(breakerRowsBefore, jdbc.queryForObject("SELECT count(*) FROM endpoint_circuit_breakers WHERE endpoint_id = ?", Integer.class, endpoint.id()));
        assertFalse(Boolean.TRUE.equals(redis.hasKey(endpointRateKey)));
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM dry_run_results WHERE event_id = ?", Integer.class, event.eventId()));
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM dry_runs WHERE tenant_id = ? AND id::text LIKE ?", Integer.class, tenant.id(), "%" + drySecret + "%"));
    }

    @Test
    void dryRunRejectsPrivateUrlsAndFailureBreakdownIsTenantScopedIncludingEmpty() throws Exception {
        var tenant = apiKeys.createTenant("Failure category tenant");
        var outsider = apiKeys.createTenant("Failure category outsider");
        var receiver = statusReceiver(429);
        var endpoint = endpoints.create(tenant.id(), receiver.url(), "429 category receiver");
        var event = events.accept(tenant.id(), "category-429", "category.event", null, mapper.readTree("{}"));
        UUID deliveryId = jdbc.queryForObject("SELECT id FROM deliveries WHERE event_id = ?", UUID.class, event.eventId());

        mvc.perform(post("/api/dry-runs").header("Authorization", bearer(tenant.apiKey()))
                        .contentType("application/json").content(mapper.writeValueAsBytes(
                                new dev.dakiya.delivery.DryRunController.Request("http://10.5.4.3/hook", List.of(event.eventId()), null, null, null))))
                .andExpect(status().isBadRequest());
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM dry_runs", Integer.class));

        assertEquals(1, worker.runBatch());
        assertEquals("HTTP_429", jdbc.queryForObject("SELECT failure_category FROM delivery_attempts WHERE delivery_id = ?", String.class, deliveryId));
        String from = Instant.now().minusSeconds(60).toString();
        String to = Instant.now().plusSeconds(60).toString();
        mvc.perform(get("/api/endpoints/{id}/failure-breakdown", endpoint.id()).header("Authorization", bearer(tenant.apiKey()))
                        .param("from", from).param("to", to))
                .andExpect(status().isOk()).andExpect(jsonPath("$.categories[0].category").value("HTTP_429"))
                .andExpect(jsonPath("$.mostCommonCategory").value("HTTP_429"))
                .andExpect(jsonPath("$.suggestedFix").isNotEmpty());
        mvc.perform(get("/api/endpoints/{id}/failure-breakdown", endpoint.id()).header("Authorization", bearer(outsider.apiKey()))
                        .param("from", from).param("to", to)).andExpect(status().isNotFound());
        var cleanEndpoint = endpoints.create(tenant.id(), receiver.url(), "empty category endpoint");
        mvc.perform(get("/api/endpoints/{id}/failure-breakdown", cleanEndpoint.id()).header("Authorization", bearer(tenant.apiKey()))
                        .param("from", from).param("to", to))
                .andExpect(status().isOk()).andExpect(jsonPath("$.categories.length()", org.hamcrest.Matchers.is(0)))
                .andExpect(jsonPath("$.mostCommonCategory").doesNotExist());
    }

    @Test
    void dryRunsAreRateLimitedPerTenant() throws Exception {
        var tenant = apiKeys.createTenant("Dry run limited tenant");
        var otherTenant = apiKeys.createTenant("Other dry run tenant");
        String url = "http://127.0.0.1:12345/hook";
        var request = new dev.dakiya.delivery.DryRunController.Request(url, List.of(), "no.match", null, null);
        for (int i = 0; i < 2; i++) {
            mvc.perform(post("/api/dry-runs").header("Authorization", bearer(tenant.apiKey()))
                            .contentType("application/json").content(mapper.writeValueAsBytes(request)))
                    .andExpect(status().isOk());
        }
        mvc.perform(post("/api/dry-runs").header("Authorization", bearer(tenant.apiKey()))
                        .contentType("application/json").content(mapper.writeValueAsBytes(request)))
                .andExpect(status().isTooManyRequests());
        mvc.perform(post("/api/dry-runs").header("Authorization", bearer(otherTenant.apiKey()))
                        .contentType("application/json").content(mapper.writeValueAsBytes(request)))
                .andExpect(status().isOk());
    }

    private Receiver statusReceiver(int statusCode) throws Exception {
        AtomicInteger calls = new AtomicInteger();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/hook", exchange -> {
            calls.incrementAndGet();
            exchange.getRequestBody().readAllBytes();
            exchange.sendResponseHeaders(statusCode, -1);
            exchange.close();
        });
        server.start();
        servers.add(server);
        return new Receiver("http://127.0.0.1:" + server.getAddress().getPort() + "/hook", calls);
    }

    private DeadDelivery createDeadDelivery(UUID tenantId, String endpointUrl, String eventType) throws Exception {
        var endpoint = endpoints.create(tenantId, endpointUrl, "Stage 3 receiver");
        return createDeadDelivery(tenantId, endpoint.id(), eventType);
    }

    private DeadDelivery createDeadDelivery(UUID tenantId, UUID endpointId, String eventType) throws Exception {
        var event = events.accept(tenantId, "stage3-" + UUID.randomUUID(), eventType, null, mapper.readTree("{\"amount\":12}"));
        UUID deliveryId = jdbc.queryForObject("SELECT id FROM deliveries WHERE event_id = ? AND endpoint_id = ?", UUID.class, event.eventId(), endpointId);
        jdbc.update("UPDATE deliveries SET status = 'DEAD', attempt_count = 1, completed_at = now() WHERE id = ?", deliveryId);
        jdbc.update("""
                INSERT INTO delivery_attempts (id, delivery_id, attempt_number, started_at, finished_at, status_code, latency_ms, error_type)
                VALUES (?, ?, 1, now() - interval '20 milliseconds', now(), 500, 20, 'HTTP_5XX')
                """, UUID.randomUUID(), deliveryId);
        return new DeadDelivery(deliveryId, event.eventId(), endpointId);
    }

    private Receiver startReceiver() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/hook", exchange -> {
            calls.incrementAndGet();
            exchange.getRequestBody().readAllBytes();
            exchange.sendResponseHeaders(204, -1);
            exchange.close();
        });
        server.start();
        servers.add(server);
        return new Receiver("http://127.0.0.1:" + server.getAddress().getPort() + "/hook", calls);
    }

    private int countReplayChildren(UUID originalId) {
        return jdbc.queryForObject("SELECT count(*) FROM deliveries WHERE replayed_from = ?", Integer.class, originalId);
    }

    private String bearer(String key) {
        return "Bearer " + key;
    }

    private record Receiver(String url, AtomicInteger calls) { }
    private record DeadDelivery(UUID deliveryId, UUID eventId, UUID endpointId) { }
}
