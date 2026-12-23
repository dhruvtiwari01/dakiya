package dev.dakiya.delivery;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class ReplayService {
    private final JdbcTemplate jdbc;
    private final long cooldownSeconds;
    private final int maxBatchSize;

    public ReplayService(
            JdbcTemplate jdbc,
            @Value("${dakiya.replay.cooldown-seconds:60}") long cooldownSeconds,
            @Value("${dakiya.replay.max-batch-size:100}") int maxBatchSize) {
        if (cooldownSeconds < 1 || maxBatchSize < 1) throw new IllegalArgumentException("Replay limits must be positive");
        this.jdbc = jdbc;
        this.cooldownSeconds = cooldownSeconds;
        this.maxBatchSize = maxBatchSize;
    }

    @Transactional
    public ReplayResult replayOne(UUID tenantId, UUID deliveryId) {
        ReplaySource source = lockSource(tenantId, deliveryId);
        return queueReplay(tenantId, source);
    }

    @Transactional
    public BulkReplayResult replayBulk(UUID tenantId, BulkReplayRequest request) {
        int limit = request.limit() == null ? maxBatchSize : request.limit();
        if (limit < 1 || limit > maxBatchSize) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Replay limit must be between 1 and the configured maximum");
        }
        if (request.from() != null && request.to() != null && !request.from().isBefore(request.to())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Replay from must be earlier than to");
        }
        DeliveryStatus status = DeliveryStatus.parse(request.status());
        StringBuilder where = new StringBuilder("e.tenant_id = ? AND ep.tenant_id = ? AND d.replayed_from IS NULL");
        List<Object> args = new ArrayList<>(List.of(tenantId, tenantId));
        if (request.eventType() != null && !request.eventType().isBlank()) {
            where.append(" AND e.event_type = ?");
            args.add(request.eventType());
        }
        if (request.endpointId() != null) {
            where.append(" AND d.endpoint_id = ?");
            args.add(request.endpointId());
        }
        if (request.from() != null) {
            where.append(" AND d.created_at >= ?");
            args.add(Timestamp.from(request.from()));
        }
        if (request.to() != null) {
            where.append(" AND d.created_at < ?");
            args.add(Timestamp.from(request.to()));
        }
        if (status != null) {
            where.append(" AND d.status = ?");
            args.add(status.name());
        }
        args.add(limit);
        List<ReplaySource> sources = jdbc.query("""
                SELECT d.id, d.event_id, d.endpoint_id
                FROM deliveries d
                JOIN events e ON e.id = d.event_id
                JOIN endpoints ep ON ep.id = d.endpoint_id
                WHERE %s
                ORDER BY d.created_at, d.id
                FOR UPDATE OF d SKIP LOCKED
                LIMIT ?
                """.formatted(where), (rs, row) -> new ReplaySource(
                rs.getObject("id", UUID.class), rs.getObject("event_id", UUID.class), rs.getObject("endpoint_id", UUID.class)),
                args.toArray());
        int queued = 0;
        for (ReplaySource source : sources) if (queueReplay(tenantId, source).queued()) queued++;
        return new BulkReplayResult(queued);
    }

    private ReplaySource lockSource(UUID tenantId, UUID deliveryId) {
        List<ReplaySource> rows = jdbc.query("""
                SELECT d.id, d.event_id, d.endpoint_id
                FROM deliveries d
                JOIN events e ON e.id = d.event_id
                JOIN endpoints ep ON ep.id = d.endpoint_id AND ep.tenant_id = e.tenant_id
                WHERE d.id = ? AND e.tenant_id = ?
                FOR UPDATE OF d
                """, (rs, row) -> new ReplaySource(
                rs.getObject("id", UUID.class), rs.getObject("event_id", UUID.class), rs.getObject("endpoint_id", UUID.class)),
                deliveryId, tenantId);
        if (rows.isEmpty()) throw new DeliveryNotFoundException();
        return rows.getFirst();
    }

    private ReplayResult queueReplay(UUID tenantId, ReplaySource source) {
        List<UUID> recent = jdbc.query("""
                SELECT replay.id
                FROM deliveries replay
                JOIN events e ON e.id = replay.event_id
                WHERE replay.replayed_from = ? AND e.tenant_id = ?
                  AND replay.created_at >= now() - (? * interval '1 second')
                ORDER BY replay.created_at DESC
                LIMIT 1
                """, (rs, row) -> rs.getObject("id", UUID.class), source.id(), tenantId, cooldownSeconds);
        if (!recent.isEmpty()) return new ReplayResult(recent.getFirst(), source.id(), false);

        UUID replayId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO deliveries (id, event_id, endpoint_id, status, attempt_count, created_at, replayed_from)
                VALUES (?, ?, ?, 'PENDING', 0, now(), ?)
                """, replayId, source.eventId(), source.endpointId(), source.id());
        return new ReplayResult(replayId, source.id(), true);
    }

    private record ReplaySource(UUID id, UUID eventId, UUID endpointId) {
    }
}
