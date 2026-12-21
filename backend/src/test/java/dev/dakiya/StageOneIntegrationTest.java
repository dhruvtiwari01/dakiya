package dev.dakiya;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.dakiya.endpoint.EndpointService;
import dev.dakiya.event.EventService;
import dev.dakiya.tenant.ApiKeyService;
import java.util.Base64;
import java.util.UUID;
import java.util.concurrent.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import static org.junit.jupiter.api.Assertions.*;

@Testcontainers
@SpringBootTest
class StageOneIntegrationTest {
    @Container static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");
    @DynamicPropertySource static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url",POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username",POSTGRES::getUsername);
        registry.add("spring.datasource.password",POSTGRES::getPassword);
        registry.add("dakiya.encryption-key",()->Base64.getEncoder().encodeToString(new byte[32]));
        registry.add("dakiya.allow-local-endpoints",()->true);
    }
    @Autowired ApiKeyService apiKeys;
    @Autowired EndpointService endpoints;
    @Autowired EventService events;
    @Autowired ObjectMapper mapper;
    @Autowired JdbcTemplate jdbc;

    @Test void apiKeyIsOnlyStoredAsHashAndAuthenticatesTenant() {
        var created=apiKeys.createTenant("Acme");
        assertEquals(created.id(),apiKeys.authenticate(created.apiKey()));
        assertNull(apiKeys.authenticate("dk_not-a-real-key"));
        byte[] stored=jdbc.queryForObject("SELECT key_hash FROM api_keys WHERE tenant_id = ?",byte[].class,created.id());
        assertNotEquals(created.apiKey(),new String(stored,java.nio.charset.StandardCharsets.UTF_8));
        assertEquals(32,stored.length);
    }

    @Test void endpointSecretIsEncryptedAndReturnedAtCreationOnly() {
        var tenant=apiKeys.createTenant("Endpoint owner");
        var created=endpoints.create(tenant.id(),"https://8.8.8.8/hook","primary");
        byte[] stored=jdbc.queryForObject("SELECT encrypted_secret FROM endpoint_secrets WHERE endpoint_id = ?",byte[].class,created.id());
        assertFalse(new String(stored,java.nio.charset.StandardCharsets.UTF_8).contains(created.signingSecret()));
        assertEquals(1,endpoints.list(tenant.id()).size());
        assertTrue(endpoints.list(UUID.randomUUID()).isEmpty());
    }

    @Test void eventIdempotencyCreatesOneEventAndOneFanout() throws Exception {
        var tenant=apiKeys.createTenant("Event owner");
        endpoints.create(tenant.id(),"https://8.8.8.8/a",null);
        endpoints.create(tenant.id(),"https://1.1.1.1/b",null);
        var payload=mapper.readTree("{\"order\":17}");
        var first=events.accept(tenant.id(),"order-17","order.created","customer-1",payload);
        var second=events.accept(tenant.id(),"order-17","order.created","customer-1",payload);
        assertEquals(first.eventId(),second.eventId());
        assertFalse(first.duplicate()); assertTrue(second.duplicate());
        assertEquals(1,jdbc.queryForObject("SELECT count(*) FROM events WHERE tenant_id = ?",Integer.class,tenant.id()));
        assertEquals(2,jdbc.queryForObject("SELECT count(*) FROM deliveries WHERE event_id = ?",Integer.class,first.eventId()));
    }

    @Test void reusingIdempotencyKeyWithDifferentPayloadConflicts() throws Exception {
        var tenant=apiKeys.createTenant("Conflict owner");
        events.accept(tenant.id(),"same-key","order.created",null,mapper.readTree("{\"order\":17}"));
        assertThrows(dev.dakiya.event.IdempotencyConflictException.class,
                () -> events.accept(tenant.id(),"same-key","order.created",null,mapper.readTree("{\"order\":18}")));
        assertEquals(1,jdbc.queryForObject("SELECT count(*) FROM events WHERE tenant_id = ?",Integer.class,tenant.id()));
    }

    @Test void eventFanoutIncludesOnlyEnabledEndpoints() throws Exception {
        var tenant=apiKeys.createTenant("Enabled owner");
        var active=endpoints.create(tenant.id(),"https://8.8.8.8/a",null);
        var disabled=endpoints.create(tenant.id(),"https://1.1.1.1/b",null);
        endpoints.update(tenant.id(),disabled.id(),null,null,false);
        var accepted=events.accept(tenant.id(),"key","event",null,mapper.readTree("{}"));
        assertEquals(1,jdbc.queryForObject("SELECT count(*) FROM deliveries WHERE event_id = ? AND endpoint_id = ?",Integer.class,accepted.eventId(),active.id()));
        assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM deliveries WHERE event_id = ? AND endpoint_id = ?",Integer.class,accepted.eventId(),disabled.id()));
    }

    @Test void concurrentIdempotentRequestsCreateOneEvent() throws Exception {
        var tenant=apiKeys.createTenant("Concurrent owner");
        var payload=mapper.readTree("{\"same\":true}");
        var pool=Executors.newFixedThreadPool(8);
        try {
            var ready=new CountDownLatch(8);
            var start=new CountDownLatch(1);
            var requests=new java.util.ArrayList<Future<EventService.AcceptedEvent>>();
            for (int i=0;i<8;i++) requests.add(pool.submit(()->{ready.countDown();start.await();return events.accept(tenant.id(),"shared-key","event",null,payload);}));
            assertTrue(ready.await(5,TimeUnit.SECONDS));
            start.countDown();
            UUID eventId=null;
            for (var request:requests) {
                var result=request.get(10,TimeUnit.SECONDS);
                if(eventId==null) eventId=result.eventId(); else assertEquals(eventId,result.eventId());
            }
            assertEquals(1,jdbc.queryForObject("SELECT count(*) FROM events WHERE tenant_id = ?",Integer.class,tenant.id()));
        } finally { pool.shutdownNow(); }
    }
}
