package dev.dakiya.delivery;

import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
public class DeliveryQueryService {
    private static final int MAX_PAGE_SIZE = 100;
    private final JdbcTemplate jdbc;

    public DeliveryQueryService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Page<DeliverySummary> byEvent(UUID tenantId, UUID eventId, DeliveryStatus status, int page, int size) {
        if (jdbc.queryForObject("SELECT count(*) FROM events WHERE id = ? AND tenant_id = ?", Integer.class, eventId, tenantId) == 0) {
            throw new DeliveryNotFoundException();
        }
        return page("JOIN events e ON e.id = d.event_id JOIN endpoints ep ON ep.id = d.endpoint_id",
                "e.tenant_id = ? AND e.id = ?", List.of(tenantId, eventId), status, page, size);
    }

    public Page<DeliverySummary> byEndpoint(UUID tenantId, UUID endpointId, DeliveryStatus status, int page, int size) {
        if (jdbc.queryForObject("SELECT count(*) FROM endpoints WHERE id = ? AND tenant_id = ?", Integer.class, endpointId, tenantId) == 0) {
            throw new DeliveryNotFoundException();
        }
        return page("JOIN events e ON e.id = d.event_id JOIN endpoints ep ON ep.id = d.endpoint_id",
                "e.tenant_id = ? AND ep.tenant_id = ? AND ep.id = ?", List.of(tenantId, tenantId, endpointId), status, page, size);
    }

    public Page<DeliverySummary> deadLetters(UUID tenantId, int page, int size) {
        return page("JOIN events e ON e.id = d.event_id JOIN endpoints ep ON ep.id = d.endpoint_id", "e.tenant_id = ? AND d.status = 'DEAD'",
                List.of(tenantId), null, page, size);
    }

    public Page<DeliverySummary> all(UUID tenantId, DeliveryStatus status, int page, int size) {
        return page("JOIN events e ON e.id = d.event_id JOIN endpoints ep ON ep.id = d.endpoint_id", "e.tenant_id = ?", List.of(tenantId), status, page, size);
    }

    public DeliveryDetail get(UUID tenantId, UUID deliveryId) {
        List<DeliverySummary> found = jdbc.query("""
                SELECT d.id, d.event_id, d.endpoint_id, d.status, d.attempt_count,
                       d.created_at, d.completed_at, d.replayed_from, e.event_type, ep.url AS endpoint_url
                FROM deliveries d JOIN events e ON e.id = d.event_id JOIN endpoints ep ON ep.id = d.endpoint_id
                WHERE d.id = ? AND e.tenant_id = ?
                """, (rs, row) -> summary(rs), deliveryId, tenantId);
        if (found.isEmpty()) throw new DeliveryNotFoundException();

        List<AttemptView> attempts = jdbc.query("""
                SELECT a.id, a.attempt_number, a.started_at, a.finished_at,
                       a.status_code, a.latency_ms, a.error_type
                FROM delivery_attempts a
                JOIN deliveries d ON d.id = a.delivery_id
                JOIN events e ON e.id = d.event_id
                WHERE d.id = ? AND e.tenant_id = ?
                ORDER BY a.attempt_number
                """, (rs, row) -> new AttemptView(
                rs.getObject("id", UUID.class), rs.getInt("attempt_number"),
                instant(rs.getTimestamp("started_at")), instant(rs.getTimestamp("finished_at")),
                (Integer) rs.getObject("status_code"), (Long) rs.getObject("latency_ms"), rs.getString("error_type")),
                deliveryId, tenantId);
        return new DeliveryDetail(found.getFirst(), attempts);
    }

    private Page<DeliverySummary> page(String joins, String filter, List<Object> filterArgs,
            DeliveryStatus status, int page, int size) {
        if (page < 0 || size < 1) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Page and size must be positive");
        int boundedSize = Math.min(size, MAX_PAGE_SIZE);
        String where = filter + (status == null ? "" : " AND d.status = ?");
        List<Object> args = new ArrayList<>(filterArgs);
        if (status != null) args.add(status.name());
        Long total = jdbc.queryForObject("SELECT count(*) FROM deliveries d " + joins + " WHERE " + where, Long.class, args.toArray());
        List<Object> rowArgs = new ArrayList<>(args);
        rowArgs.add(boundedSize);
        rowArgs.add((long) page * boundedSize);
        List<DeliverySummary> rows = jdbc.query("""
                SELECT d.id, d.event_id, d.endpoint_id, d.status, d.attempt_count,
                       d.created_at, d.completed_at, d.replayed_from, e.event_type, ep.url AS endpoint_url
                FROM deliveries d %s
                WHERE %s
                ORDER BY d.created_at DESC, d.id DESC
                LIMIT ? OFFSET ?
                """.formatted(joins, where), (rs, row) -> summary(rs), rowArgs.toArray());
        return new PageImpl<>(rows, PageRequest.of(page, boundedSize), total);
    }

    private DeliverySummary summary(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new DeliverySummary(rs.getObject("id", UUID.class), rs.getObject("event_id", UUID.class),
                rs.getObject("endpoint_id", UUID.class), DeliveryStatus.valueOf(rs.getString("status")),
                rs.getInt("attempt_count"), instant(rs.getTimestamp("created_at")),
                instant(rs.getTimestamp("completed_at")), rs.getObject("replayed_from", UUID.class),
                rs.getString("event_type"), rs.getString("endpoint_url"));
    }

    private java.time.Instant instant(Timestamp value) {
        return value == null ? null : value.toInstant();
    }
}
