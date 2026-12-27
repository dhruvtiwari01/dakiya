package dev.dakiya.metrics;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
public class TenantSummaryService {
    private final JdbcTemplate jdbc;

    public TenantSummaryService(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    public Summary get(UUID tenantId) {
        Aggregate aggregate = jdbc.queryForObject("""
                SELECT COALESCE(100.0 * count(*) FILTER (WHERE d.status = 'SUCCEEDED') /
                    NULLIF(count(*) FILTER (WHERE d.status IN ('SUCCEEDED','DEAD','CANCELLED')), 0), 0) AS success_rate,
                    COALESCE((SELECT percentile_cont(0.95) WITHIN GROUP (ORDER BY a.latency_ms)
                              FROM delivery_attempts a JOIN deliveries da ON da.id = a.delivery_id
                              JOIN events ea ON ea.id = da.event_id
                              WHERE ea.tenant_id = ? AND a.latency_ms IS NOT NULL), 0) AS p95_latency,
                    count(*) FILTER (WHERE d.status IN ('PENDING','RETRY_WAIT','PROCESSING','PAUSED')) AS pending_count,
                    count(*) FILTER (WHERE d.status IN ('SUCCEEDED','DEAD','CANCELLED')) AS completed_count,
                    COALESCE(extract(epoch FROM now() - min(d.created_at) FILTER
                        (WHERE d.status IN ('PENDING','RETRY_WAIT')))*1000, 0) AS queue_lag_ms
                FROM deliveries d JOIN events e ON e.id = d.event_id WHERE e.tenant_id = ?
                """, (rs, row) -> new Aggregate(rs.getDouble("success_rate"), rs.getDouble("p95_latency"),
                rs.getLong("pending_count"), rs.getLong("completed_count"), rs.getDouble("queue_lag_ms")), tenantId, tenantId);
        List<RecentFailure> failures = jdbc.query("""
                SELECT d.id AS delivery_id, e.event_type, d.endpoint_id, a.status_code, a.error_type,
                       a.failure_category, a.finished_at
                FROM deliveries d JOIN events e ON e.id = d.event_id
                JOIN LATERAL (SELECT * FROM delivery_attempts attempt WHERE attempt.delivery_id=d.id
                              ORDER BY attempt.attempt_number DESC LIMIT 1) a ON true
                WHERE e.tenant_id = ? AND a.error_type IS NOT NULL
                ORDER BY a.finished_at DESC NULLS LAST LIMIT 10
                """, (rs, row) -> new RecentFailure(rs.getObject("delivery_id", UUID.class), rs.getString("event_type"),
                rs.getObject("endpoint_id", UUID.class), (Integer) rs.getObject("status_code"), rs.getString("error_type"),
                rs.getString("failure_category"), rs.getTimestamp("finished_at") == null ? null : rs.getTimestamp("finished_at").toInstant()), tenantId);
        List<DailyActivity> activity = jdbc.query("""
                SELECT day::date AS day,
                    count(d.id) FILTER (WHERE d.status = 'SUCCEEDED') AS succeeded,
                    count(d.id) FILTER (WHERE d.status IN ('DEAD','CANCELLED')) AS failed
                FROM generate_series(current_date - 6, current_date, interval '1 day') day
                LEFT JOIN events e ON e.tenant_id = ?
                LEFT JOIN deliveries d ON d.event_id = e.id AND d.created_at >= day AND d.created_at < day + interval '1 day'
                GROUP BY day ORDER BY day
                """, (rs, row) -> new DailyActivity(rs.getDate("day").toLocalDate().toString(),
                rs.getLong("succeeded"), rs.getLong("failed")), tenantId);
        return new Summary(aggregate.successRate(), aggregate.p95Latency(), aggregate.pendingCount(), aggregate.completedCount(),
                Math.max(0, Math.round(aggregate.queueLagMs())), failures, activity);
    }

    private record Aggregate(double successRate, double p95Latency, long pendingCount, long completedCount, double queueLagMs) { }
    public record RecentFailure(UUID deliveryId, String eventType, UUID endpointId, Integer statusCode,
            String errorType, String failureCategory, Instant occurredAt) { }
    public record DailyActivity(String day, long succeeded, long failed) { }
    public record Summary(double successRate, double p95DeliveryLatencyMs, long pendingCount, long completedDeliveryCount,
            long queueLagMs, List<RecentFailure> recentFailures, List<DailyActivity> activity) { }
}
