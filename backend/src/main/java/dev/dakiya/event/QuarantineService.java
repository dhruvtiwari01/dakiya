package dev.dakiya.event;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.NOT_FOUND;

@Service
public class QuarantineService {
    private final JdbcTemplate jdbc;

    public QuarantineService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional(readOnly = true)
    public List<QuarantinedEvent> list(UUID tenantId, int limit, int offset) {
        if (limit < 1 || limit > 100 || offset < 0) throw new org.springframework.web.server.ResponseStatusException(
                org.springframework.http.HttpStatus.BAD_REQUEST, "Invalid page bounds");
        return jdbc.query("""
                SELECT id, event_type, quarantine_reason, quarantined_at
                FROM events WHERE tenant_id = ? AND quarantined_at IS NOT NULL
                ORDER BY quarantined_at DESC, id LIMIT ? OFFSET ?
                """, (rs, row) -> new QuarantinedEvent(rs.getObject("id", UUID.class), rs.getString("event_type"),
                rs.getString("quarantine_reason"), rs.getTimestamp("quarantined_at").toInstant()), tenantId, limit, offset);
    }

    @Transactional
    public int release(UUID tenantId, UUID eventId) {
        requireOwned(tenantId, eventId);
        jdbc.update("UPDATE events SET quarantined_at = NULL, quarantine_reason = NULL WHERE id = ?", eventId);
        return jdbc.update("""
                UPDATE deliveries SET status = 'PENDING', attempt_count = 0, retry_count = 0,
                    next_attempt_at = NULL, completed_at = NULL, lease_until = NULL, lease_token = NULL
                WHERE event_id = ? AND status = 'PAUSED'
                """, eventId);
    }

    @Transactional
    public int discard(UUID tenantId, UUID eventId) {
        requireOwned(tenantId, eventId);
        jdbc.update("UPDATE events SET quarantined_at = COALESCE(quarantined_at, ?), quarantine_reason = COALESCE(quarantine_reason, 'DISCARDED') WHERE id = ?",
                Timestamp.from(Instant.now()), eventId);
        return jdbc.update("UPDATE deliveries SET status = 'CANCELLED', completed_at = now(), lease_until = NULL, lease_token = NULL WHERE event_id = ? AND status NOT IN ('SUCCEEDED', 'CANCELLED')", eventId);
    }

    private void requireOwned(UUID tenantId, UUID eventId) {
        if (!Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM events WHERE id = ? AND tenant_id = ?)", Boolean.class, eventId, tenantId))) {
            throw new ResponseStatusException(NOT_FOUND);
        }
    }

    public record QuarantinedEvent(UUID id, String eventType, String reason, Instant quarantinedAt) { }
}
