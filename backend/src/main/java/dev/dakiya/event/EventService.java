package dev.dakiya.event;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import dev.dakiya.tenant.TenantQuotaService;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class EventService {
    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final TenantQuotaService quotas;
    public EventService(JdbcTemplate jdbc, ObjectMapper mapper, TenantQuotaService quotas) { this.jdbc=jdbc; this.mapper=mapper; this.quotas=quotas; }

    @Transactional
    public AcceptedEvent accept(UUID tenantId, String idempotencyKey, String eventType, String orderingKey, JsonNode payload) {
        UUID candidateId=UUID.randomUUID();
        String json;
        try { json=mapper.writeValueAsString(payload); }
        catch (Exception e) { throw new IllegalArgumentException("Payload must be valid JSON",e); }
        // Tenant serialization keeps demo quotas correct when requests race across API instances.
        jdbc.queryForObject("SELECT id FROM tenants WHERE id = ? FOR UPDATE", UUID.class, tenantId);
        ExistingEvent beforeInsert = jdbc.query("SELECT id, payload = CAST(? AS jsonb) AS same_payload FROM events WHERE tenant_id = ? AND idempotency_key = ?",
                (rs, row) -> new ExistingEvent(rs.getObject("id", UUID.class), rs.getBoolean("same_payload")), json, tenantId, idempotencyKey)
                .stream().findFirst().orElse(null);
        if (beforeInsert != null) {
            if (!beforeInsert.samePayload()) throw new IdempotencyConflictException();
            return new AcceptedEvent(beforeInsert.id(), true);
        }
        quotas.lockAndCheckEvent(tenantId, json.getBytes(java.nio.charset.StandardCharsets.UTF_8).length);
        int inserted=jdbc.update("INSERT INTO events (id, tenant_id, idempotency_key, event_type, ordering_key, payload, created_at) VALUES (?, ?, ?, ?, ?, CAST(? AS jsonb), ?) ON CONFLICT (tenant_id, idempotency_key) DO NOTHING",
                candidateId,tenantId,idempotencyKey,eventType,orderingKey,json,Timestamp.from(Instant.now()));
        if (inserted == 1) {
            jdbc.update("INSERT INTO deliveries (id, event_id, endpoint_id, status, attempt_count, created_at) SELECT gen_random_uuid(), ?, e.id, 'PENDING', 0, now() FROM endpoints e WHERE e.tenant_id = ? AND e.enabled = TRUE", candidateId, tenantId);
            return new AcceptedEvent(candidateId, false);
        }

        ExistingEvent existing = jdbc.queryForObject(
                "SELECT id, payload = CAST(? AS jsonb) AS same_payload FROM events WHERE tenant_id = ? AND idempotency_key = ?",
                (rs, row) -> new ExistingEvent(rs.getObject("id", UUID.class), rs.getBoolean("same_payload")),
                json, tenantId, idempotencyKey);
        if (!existing.samePayload()) throw new IdempotencyConflictException();
        return new AcceptedEvent(existing.id(), true);
    }
    private record ExistingEvent(UUID id, boolean samePayload) { }
    public record AcceptedEvent(UUID eventId, boolean duplicate) { }
}
