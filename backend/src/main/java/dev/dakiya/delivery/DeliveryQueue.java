package dev.dakiya.delivery;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
public class DeliveryQueue {
    private static final String RECOVER_EXPIRED = """
            WITH expired AS MATERIALIZED (
                SELECT id, attempt_count, retry_count
                FROM deliveries
                WHERE status = 'PROCESSING' AND lease_until <= now()
                ORDER BY lease_until
                FOR UPDATE SKIP LOCKED
                LIMIT ?
            ), attempts AS (
                UPDATE delivery_attempts a
                SET finished_at = now(),
                    latency_ms = GREATEST(0, (extract(epoch FROM (now() - a.started_at)) * 1000)::bigint),
                    error_type = 'WORKER_CRASH',
                    error_message = 'Worker lease expired'
                FROM expired e
                WHERE a.delivery_id = e.id
                  AND a.attempt_number = e.attempt_count
                  AND a.finished_at IS NULL
                RETURNING a.delivery_id
            )
            UPDATE deliveries d
            SET status = CASE WHEN e.retry_count + 1 >= ? THEN 'DEAD' ELSE 'PENDING' END,
                retry_count = e.retry_count + 1,
                completed_at = CASE WHEN e.retry_count + 1 >= ? THEN now() ELSE NULL END,
                lease_until = NULL,
                lease_token = NULL
            FROM expired e
            LEFT JOIN attempts a ON a.delivery_id = e.id
            WHERE d.id = e.id
            """;

    private static final String CLAIM_READY = """
            WITH tenant_locks AS MATERIALIZED (
                SELECT id FROM tenants ORDER BY id FOR UPDATE SKIP LOCKED
            ), ranked AS MATERIALIZED (
                SELECT d.id, current_event.tenant_id, t.scheduler_weight,
                       GREATEST(0, t.max_in_flight - (SELECT count(*) FROM deliveries active JOIN events active_event ON active_event.id = active.event_id WHERE active_event.tenant_id = current_event.tenant_id AND active.status = 'PROCESSING')) AS tenant_slots,
                       row_number() OVER (PARTITION BY current_event.tenant_id ORDER BY COALESCE(d.next_attempt_at, d.created_at), d.created_at, d.id) AS tenant_position
                FROM deliveries d
                JOIN events current_event ON current_event.id = d.event_id
                JOIN tenants t ON t.id = current_event.tenant_id
                JOIN tenant_locks tl ON tl.id = t.id
                WHERE ((d.status = 'PENDING' AND (d.next_attempt_at IS NULL OR d.next_attempt_at <= now()))
                   OR (d.status = 'RETRY_WAIT' AND d.next_attempt_at <= now()))
                AND NOT EXISTS (
                    SELECT 1
                    FROM deliveries earlier
                    JOIN events earlier_event ON earlier_event.id = earlier.event_id
                    WHERE earlier.endpoint_id = d.endpoint_id
                      AND earlier_event.ordering_key = current_event.ordering_key
                      AND current_event.ordering_key IS NOT NULL
                      AND (earlier_event.created_at, earlier_event.id, earlier.created_at, earlier.id)
                          < (current_event.created_at, current_event.id, d.created_at, d.id)
                      AND earlier.status NOT IN ('SUCCEEDED', 'DEAD')
                )
            ), candidates AS MATERIALIZED (
                SELECT d.id
                FROM deliveries d JOIN ranked r ON r.id = d.id
                WHERE r.tenant_position <= r.tenant_slots
                ORDER BY floor((r.tenant_position - 1)::numeric / r.scheduler_weight), r.tenant_id, r.tenant_position
                FOR UPDATE OF d SKIP LOCKED
                LIMIT ?
            ), claimed AS (
                UPDATE deliveries d
                SET status = 'PROCESSING',
                    attempt_count = d.attempt_count + 1,
                    next_attempt_at = NULL,
                    lease_until = now() + (? * interval '1 millisecond'),
                    lease_token = gen_random_uuid()
                FROM candidates c
                WHERE d.id = c.id
                RETURNING d.id, d.event_id, d.endpoint_id, d.attempt_count, d.retry_count, d.lease_token
            ), attempts AS (
                INSERT INTO delivery_attempts (id, delivery_id, attempt_number, started_at)
                SELECT gen_random_uuid(), c.id, c.attempt_count, now()
                FROM claimed c
                RETURNING delivery_id
            )
            SELECT c.id, c.event_id, c.endpoint_id, c.lease_token, c.attempt_count, c.retry_count,
                   ep.url, ep.rate_limit_capacity, ep.rate_limit_per_second, ep.concurrency_limit,
                   e.event_type, e.payload::text AS payload,
                   (SELECT es.encrypted_secret
                    FROM endpoint_secrets es
                    WHERE es.endpoint_id = ep.id
                    ORDER BY es.created_at DESC
                    LIMIT 1) AS encrypted_endpoint_secret
            FROM claimed c
            JOIN attempts a ON a.delivery_id = c.id
            JOIN endpoints ep ON ep.id = c.endpoint_id
            JOIN events e ON e.id = c.event_id
            """;

    private final JdbcTemplate jdbc;
    private final int maxAttempts;
    private final long leaseTimeoutMs;

    public DeliveryQueue(
            JdbcTemplate jdbc,
            @Value("${dakiya.worker.max-attempts:5}") int maxAttempts,
            @Value("${dakiya.worker.lease-timeout-ms:120000}") long leaseTimeoutMs) {
        if (maxAttempts < 1 || leaseTimeoutMs < 1) throw new IllegalArgumentException("Worker limits must be positive");
        this.jdbc = jdbc;
        this.maxAttempts = maxAttempts;
        this.leaseTimeoutMs = leaseTimeoutMs;
    }

    @Transactional
    public List<ClaimedDelivery> claimBatch(int batchSize) {
        if (batchSize < 1) return List.of();
        jdbc.update(RECOVER_EXPIRED, batchSize, maxAttempts, maxAttempts);
        return jdbc.query(CLAIM_READY, (rs, row) -> new ClaimedDelivery(
                rs.getObject("id", UUID.class),
                rs.getObject("event_id", UUID.class),
                rs.getObject("endpoint_id", UUID.class),
                rs.getObject("lease_token", UUID.class),
                rs.getBytes("encrypted_endpoint_secret"),
                rs.getInt("attempt_count"),
                rs.getString("url"),
                rs.getString("event_type"),
                rs.getString("payload"),
                rs.getInt("rate_limit_capacity"),
                rs.getDouble("rate_limit_per_second"),
                rs.getInt("concurrency_limit"),
                rs.getInt("retry_count")), batchSize, leaseTimeoutMs);
    }

    @Transactional
    public boolean rescheduleWithoutAttempt(ClaimedDelivery delivery, Instant retryAt) {
        int updated = jdbc.update("""
                UPDATE deliveries
                SET status = 'PENDING', attempt_count = GREATEST(0, attempt_count - 1),
                    next_attempt_at = ?, lease_until = NULL, lease_token = NULL
                WHERE id = ? AND status = 'PROCESSING' AND lease_token = ?
                """, Timestamp.from(retryAt), delivery.deliveryId(), delivery.leaseToken());
        if (updated == 0) return false;
        jdbc.update("DELETE FROM delivery_attempts WHERE delivery_id = ? AND attempt_number = ? AND finished_at IS NULL",
                delivery.deliveryId(), delivery.attemptNumber());
        return true;
    }

    @Transactional
    public boolean recordResult(ClaimedDelivery delivery, DeliveryResult result, Instant retryAt) {
        boolean success = result.succeeded();
        boolean retryAfter = !success && result.retryAfter() != null && result.retryAfter().isAfter(Instant.now());
        boolean dead = !success && !retryAfter && delivery.retryCount() + 1 >= maxAttempts;
        String status = success ? "SUCCEEDED" : dead ? "DEAD" : "RETRY_WAIT";
        Timestamp nextAttempt = success || dead ? null : Timestamp.from(retryAt);
        Timestamp completedAt = success || dead ? Timestamp.from(Instant.now()) : null;
        int updated = jdbc.update("""
                UPDATE deliveries
                SET status = ?, retry_count = CASE WHEN ? THEN retry_count ELSE retry_count + 1 END,
                    next_attempt_at = ?, completed_at = ?, lease_until = NULL, lease_token = NULL
                WHERE id = ? AND status = 'PROCESSING' AND lease_token = ?
                """, status, retryAfter, nextAttempt, completedAt, delivery.deliveryId(), delivery.leaseToken());
        if (updated == 0) return false;

        String errorMessage = result.errorMessage();
        if (errorMessage != null && errorMessage.length() > 512) errorMessage = errorMessage.substring(0, 512);
        jdbc.update("""
                UPDATE delivery_attempts
                SET finished_at = ?, status_code = ?, latency_ms = ?, error_type = ?, error_message = ?
                WHERE delivery_id = ? AND attempt_number = ? AND finished_at IS NULL
                """, Timestamp.from(Instant.now()), result.statusCode(), result.latencyMs(), result.errorType(),
                errorMessage, delivery.deliveryId(), delivery.attemptNumber());
        return true;
    }
}
