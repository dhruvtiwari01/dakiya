package dev.dakiya;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import dev.dakiya.endpoint.EndpointService;
import dev.dakiya.endpoint.EndpointUrlValidator;
import dev.dakiya.event.EventService;
import dev.dakiya.tenant.ApiKeyService;
import dev.dakiya.tenant.DemoTenantService;
import dev.dakiya.tenant.InboxService;
import dev.dakiya.worker.DeliveryWorker;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.data.redis.core.StringRedisTemplate;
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
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@Testcontainers
@SpringBootTest
@AutoConfigureMockMvc
class StageEightAccessIntegrationTest {
    @Container static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");
    @Container static final GenericContainer<?> REDIS = new GenericContainer<>(DockerImageName.parse("redis:7-alpine")).withExposedPorts(6379);
    private static final AtomicInteger INBOX_CALLS = new AtomicInteger();
    private static final AtomicReference<InboxService> INBOX_SERVICE = new AtomicReference<>();
    private static final HttpServer INBOX_SERVER = startInboxServer();
    private static final String INBOX_BASE = "http://127.0.0.1:" + INBOX_SERVER.getAddress().getPort();

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.data.redis.url", () -> "redis://" + REDIS.getHost() + ":" + REDIS.getMappedPort(6379));
        registry.add("dakiya.encryption-key", () -> Base64.getEncoder().encodeToString(new byte[32]));
        registry.add("dakiya.allow-http-endpoints", () -> false);
        registry.add("dakiya.allow-local-endpoints", () -> false);
        registry.add("dakiya.inbox.base-url", () -> INBOX_BASE);
        registry.add("dakiya.demo.max-live-tenants", () -> 20);
        registry.add("dakiya.demo.creations-per-ip", () -> 20);
        registry.add("dakiya.demo.max-endpoints", () -> 3);
        registry.add("dakiya.demo.max-events-per-day", () -> 200);
        registry.add("dakiya.demo.max-payload-bytes", () -> 16384);
    }

    @Autowired ApiKeyService apiKeys;
    @Autowired EndpointService endpoints;
    @Autowired EventService events;
    @Autowired DeliveryWorker worker;
    @Autowired DemoTenantService demos;
    @Autowired InboxService inbox;
    @Autowired EndpointUrlValidator validator;
    @Autowired JdbcTemplate jdbc;
    @Autowired StringRedisTemplate redis;
    @Autowired ObjectMapper mapper;
    @Autowired MockMvc mvc;

    @BeforeEach
    void registerInboxServiceForLocalReceiver() { INBOX_SERVICE.set(inbox); }

    @AfterAll static void stopInboxServer() { INBOX_SERVER.stop(0); }

    @AfterEach
    void clearData() {
        jdbc.execute("TRUNCATE dry_run_results, dry_runs, inbox_requests, delivery_attempts, deliveries, events, endpoint_circuit_breakers, endpoint_secrets, endpoints, api_keys, tenants CASCADE");
        redis.getConnectionFactory().getConnection().serverCommands().flushDb();
    }

    @Test
    void developmentCorsAllowsTheViteOrigin() throws Exception {
        mvc.perform(options("/api/summary")
                        .header("Origin", "http://localhost:5173")
                        .header("Access-Control-Request-Method", "GET"))
                .andExpect(status().isOk())
                .andExpect(header().string("Access-Control-Allow-Origin", "http://localhost:5173"));
    }

    @Test
    void demoTenantIsCreatedOnceAndCreationIsRateLimitedPerIp() throws Exception {
        String first = mvc.perform(post("/api/demo-tenants"))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.apiKey").isNotEmpty())
                .andExpect(jsonPath("$.expiresAt").isNotEmpty()).andExpect(jsonPath("$.inboxUrl").isNotEmpty())
                .andReturn().getResponse().getContentAsString();
        UUID tenantId = UUID.fromString(mapper.readTree(first).get("id").asText());
        String key = mapper.readTree(first).get("apiKey").asText();
        assertNotNull(apiKeys.authenticate(key));
        assertTrue(mapper.readTree(first).get("expiresAt").asText().startsWith(Instant.now().plusSeconds(23 * 3600L).toString().substring(0, 10)));
        assertEquals(tenantId, apiKeys.authenticate(key));

        for (int i = 0; i < 19; i++) mvc.perform(post("/api/demo-tenants")).andExpect(status().isCreated());
        mvc.perform(post("/api/demo-tenants")).andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.status").value(429))
                .andExpect(jsonPath("$.detail").value("Demo creation rate limit reached for this IP"));
    }

    @Test
    void demoEndpointEventAndPayloadQuotasReturnClearStatuses() throws Exception {
        var created = apiKeys.createDemoTenant(Instant.now().plusSeconds(3600));
        for (int i = 0; i < 3; i++) endpoints.create(created.id(), "https://8.8.8.8/hook-" + i, "demo endpoint");
        var endpointLimit = assertThrows(org.springframework.web.server.ResponseStatusException.class,
                () -> endpoints.create(created.id(), "https://8.8.8.8/too-many", "demo endpoint"));
        assertEquals(429, endpointLimit.getStatusCode().value());

        String tooLarge = "{\"data\":\"" + "x".repeat(16_384) + "\"}";
        assertTrue(tooLarge.getBytes(StandardCharsets.UTF_8).length > 16_384);
        assertThrows(org.springframework.web.server.ResponseStatusException.class,
                () -> events.accept(created.id(), "oversized", "demo.test", null, mapper.readTree(tooLarge)));

        jdbc.update("""
                INSERT INTO events (id, tenant_id, idempotency_key, event_type, payload)
                SELECT gen_random_uuid(), ?, 'quota-' || n, 'demo.test', '{}'::jsonb FROM generate_series(1, 200) n
                """, created.id());
        var dailyLimit = assertThrows(org.springframework.web.server.ResponseStatusException.class,
                () -> events.accept(created.id(), "event-201", "demo.test", null, mapper.readTree("{}")));
        assertEquals(429, dailyLimit.getStatusCode().value());
        assertTrue(dailyLimit.getReason().contains("200 events per UTC day"));
    }

    @Test
    void expiredDemoTenantAndItsDataAreDeleted() {
        var created = apiKeys.createDemoTenant(Instant.now().plusSeconds(3600));
        UUID endpoint = endpoints.create(created.id(), "https://8.8.8.8/expiry", "expires with demo").id();
        jdbc.update("UPDATE tenants SET expires_at = ? WHERE id = ?", java.sql.Timestamp.from(Instant.now().minusSeconds(5)), created.id());
        assertEquals(1, demos.deleteExpired());
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM tenants WHERE id = ?", Integer.class, created.id()));
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM endpoints WHERE id = ?", Integer.class, endpoint));
        assertNull(apiKeys.authenticate(created.apiKey()));
    }

    @Test
    void inboxStoresRequestsIsTenantScopedAndExplicitAllowDoesNotPermitOtherPrivateUrls() throws Exception {
        var owner = apiKeys.createTenant("Inbox owner");
        var other = apiKeys.createTenant("Inbox other");
        String url = inbox.url(owner.id()).url();
        String token = url.substring(url.lastIndexOf('/') + 1);
        mvc.perform(post("/inbox/{token}", token).header("Dakiya-Event-Id", "evt-1")
                        .header("X-Demo", "sample").contentType("application/json").content("{\"sent\":true}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.received").value(true));
        mvc.perform(get("/api/inbox").header("Authorization", "Bearer " + owner.apiKey()))
                .andExpect(status().isOk()).andExpect(jsonPath("$[0].headers.Dakiya-Event-Id").value("evt-1"))
                .andExpect(jsonPath("$[0].body").value("{\"sent\":true}"));
        mvc.perform(get("/api/inbox").header("Authorization", "Bearer " + other.apiKey()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()", org.hamcrest.Matchers.is(0)));
        assertThrows(org.springframework.web.server.ResponseStatusException.class,
                () -> inbox.receive(token, java.util.Map.of(), new byte[65_537]));
        assertTrue(validator.isInboxUri(java.net.URI.create(url)));
        assertThrows(IllegalArgumentException.class, () -> validator.validate(INBOX_BASE + "/private-path"));
        assertThrows(IllegalArgumentException.class, () -> validator.validate("http://127.0.0.1:" + INBOX_SERVER.getAddress().getPort() + "/hook"));
    }

    @Test
    void deliveryToExplicitInboxAllowWorksAndPrivateDestinationRemainsBlocked() {
        var tenant = apiKeys.createTenant("Inbox delivery tenant");
        String token = inbox.url(tenant.id()).url().substring(inbox.url(tenant.id()).url().lastIndexOf('/') + 1);
        EndpointService.Created endpoint = endpoints.create(tenant.id(), INBOX_BASE + "/inbox/" + token, "built-in inbox");
        var accepted = events.accept(tenant.id(), "send-to-inbox", "demo.test", null, read("{}"));
        assertEquals(1, worker.runBatch());
        assertEquals(1, INBOX_CALLS.getAndSet(0));
        assertEquals("SUCCEEDED", jdbc.queryForObject("SELECT status FROM deliveries WHERE event_id = ? AND endpoint_id = ?", String.class, accepted.eventId(), endpoint.id()));
        var received = inbox.list(tenant.id(), 10, 0);
        assertEquals(1, received.size());
        assertTrue(inbox.verify(tenant.id(), received.getFirst().id(), endpoint.id()).valid());
        assertThrows(IllegalArgumentException.class, () -> endpoints.create(tenant.id(), "http://127.0.0.1:8181/hook", "blocked private"));
    }

    @Test
    void summaryIsTenantScoped() throws Exception {
        var tenant = apiKeys.createTenant("Summary owner");
        var other = apiKeys.createTenant("Summary other");
        endpoints.create(tenant.id(), "https://8.8.8.8/summary-owner", "owner endpoint");
        endpoints.create(other.id(), "https://8.8.8.8/summary-other-1", "other endpoint one");
        endpoints.create(other.id(), "https://8.8.8.8/summary-other-2", "other endpoint two");
        var event = events.accept(tenant.id(), "summary-event", "summary.test", null, read("{}"));
        mvc.perform(get("/api/summary").header("Authorization", "Bearer " + tenant.apiKey()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.successRate").value(0))
                .andExpect(jsonPath("$.pendingCount").value(1))
                .andExpect(jsonPath("$.completedDeliveryCount").value(0))
                .andExpect(jsonPath("$.activity.length()").value(7));
        events.accept(other.id(), "other-event", "summary.test", null, read("{}"));
        assertEquals(event.eventId(), jdbc.queryForObject("SELECT id FROM events WHERE tenant_id = ?", UUID.class, tenant.id()));
        mvc.perform(get("/api/summary").header("Authorization", "Bearer " + other.apiKey()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.pendingCount").value(2));
    }

    @Test
    void deliveryListIsTenantScopedAndSupportsStatusFilter() throws Exception {
        var owner = apiKeys.createTenant("Delivery list owner");
        var other = apiKeys.createTenant("Delivery list other");
        endpoints.create(owner.id(), "https://8.8.8.8/list-owner", "owner endpoint");
        endpoints.create(other.id(), "https://8.8.8.8/list-other", "other endpoint");
        events.accept(owner.id(), "owner-delivery", "list.test", null, read("{}"));
        events.accept(other.id(), "other-delivery", "list.test", null, read("{}"));

        mvc.perform(get("/api/deliveries").header("Authorization", "Bearer " + owner.apiKey()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].status").value("PENDING"))
                .andExpect(jsonPath("$.content[0].eventType").value("list.test"))
                .andExpect(jsonPath("$.content[0].endpointUrl").value("https://8.8.8.8/list-owner"));
        mvc.perform(get("/api/deliveries?status=SUCCEEDED").header("Authorization", "Bearer " + owner.apiKey()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(0));
    }

    private com.fasterxml.jackson.databind.JsonNode read(String json) {
        try { return mapper.readTree(json); } catch (Exception e) { throw new IllegalStateException(e); }
    }

    private static HttpServer startInboxServer() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/inbox", exchange -> {
                INBOX_CALLS.incrementAndGet();
                java.util.Map<String, String> headers = new java.util.concurrent.ConcurrentHashMap<>();
                exchange.getRequestHeaders().forEach((name, values) -> headers.put(name, String.join(",", values)));
                byte[] body = exchange.getRequestBody().readAllBytes();
                String path = exchange.getRequestURI().getPath();
                String token = path.substring(path.lastIndexOf('/') + 1);
                int status = 200;
                try { INBOX_SERVICE.get().receive(token, headers, body); }
                catch (org.springframework.web.server.ResponseStatusException rejected) { status = rejected.getStatusCode().value(); }
                exchange.sendResponseHeaders(status, -1);
                exchange.close();
            });
            server.start();
            return server;
        } catch (Exception e) { throw new ExceptionInInitializerError(e); }
    }
}
