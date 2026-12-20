package dev.dakiya.event;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class EventService {
    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    public EventService(JdbcTemplate jdbc, ObjectMapper mapper) { this.jdbc=jdbc; this.mapper=mapper; }

    @Transactional
    public AcceptedEvent accept(UUID tenantId, String idempotencyKey, String eventType, String orderingKey, JsonNode payload) {
        UUID candidateId=UUID.randomUUID();
        String json;
        try { json=mapper.writeValueAsString(payload); }
        catch (Exception e) { throw new IllegalArgumentException("Payload must be valid JSON",e); }
        int inserted=jdbc.update("INSERT INTO events (id, tenant_id, idempotency_key, event_type, ordering_key, payload, created_at) VALUES (?, ?, ?, ?, ?, CAST(? AS jsonb), ?) ON CONFLICT (tenant_id, idempotency_key) DO NOTHING",
                candidateId,tenantId,idempotencyKey,eventType,orderingKey,json,Timestamp.from(Instant.now()));
        UUID eventId=jdbc.queryForObject("SELECT id FROM events WHERE tenant_id = ? AND idempotency_key = ?", UUID.class, tenantId,idempotencyKey);
        if (inserted == 1) {
            jdbc.update("INSERT INTO deliveries (id, event_id, endpoint_id, status, attempt_count, created_at) SELECT gen_random_uuid(), ?, e.id, 'PENDING', 0, now() FROM endpoints e WHERE e.tenant_id = ? AND e.enabled = TRUE", eventId, tenantId);
        }
        return new AcceptedEvent(eventId, inserted == 0);
    }
    public record AcceptedEvent(UUID eventId, boolean duplicate) { }
}
