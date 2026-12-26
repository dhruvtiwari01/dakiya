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
                    failure_category = 'TIMEOUT',
                    error_message = 'Worker lease expired'
                FROM expired e
                WHERE a.delivery_id = e.id
                  AND a.attempt_number = e.attempt_count
                  AND a.finished_at IS NULL
                RETURNING a.delivery_id
            ), recovered AS (
            UPDATE deliveries d
            SET status = CASE WHEN e.retry_count + 1 >= ? THEN 'DEAD' ELSE 'PENDING' END,
                retry_count = e.retry_count + 1,
                completed_at = CASE WHEN e.retry_count + 1 >= ? THEN now() ELSE NULL END,
                lease_until = NULL,
                lease_token = NULL
            FROM expired e
            LEFT JOIN attempts a ON a.delivery_id = e.id
            WHERE d.id = e.id
            RETURNING d.id, d.event_id, d.status
            ), quarantined_events AS (
                UPDATE events target_event SET quarantined_at = COALESCE(target_event.quarantined_at, now()),
                    quarantine_reason = COALESCE(target_event.quarantine_reason, 'DELIVERY_DEAD')
                FROM recovered r WHERE r.event_id = target_event.id AND r.status = 'DEAD'
                RETURNING target_event.id
            )
            UPDATE deliveries paused SET status = 'PAUSED', lease_until = NULL, lease_token = NULL
            FROM quarantined_events qe
            WHERE paused.event_id = qe.id AND paused.status IN ('PENDING', 'RETRY_WAIT')
            """;

    private static final String CLAIM_READY = """
            WITH tenant_locks AS MATERIALIZED (
                SELECT id, scheduler_weight, max_in_flight FROM tenants ORDER BY id FOR UPDATE SKIP LOCKED
            ), active_counts AS MATERIALIZED (
                SELECT active_event.tenant_id, count(*) AS in_flight
                FROM deliveries active
                JOIN events active_event ON active_event.id = active.event_id
                WHERE active.status = 'PROCESSING'
                GROUP BY active_event.tenant_id
            ), per_tenant AS MATERIALIZED (
                -- Bounding candidates first avoids sorting a large backlog when only a few slots are available.
                SELECT tl.id AS tenant_id, tl.scheduler_weight, candidate.id,
                       row_number() OVER (PARTITION BY tl.id ORDER BY candidate.due_at, candidate.created_at, candidate.id) AS tenant_position
                FROM tenant_locks tl
                LEFT JOIN active_counts ON active_counts.tenant_id = tl.id
                JOIN LATERAL (
                    SELECT d.id, COALESCE(d.next_attempt_at, d.created_at) AS due_at, d.created_at
                    FROM deliveries d
                    JOIN events current_event ON current_event.id = d.event_id
                    WHERE current_event.tenant_id = tl.id
                      AND current_event.quarantined_at IS NULL
                      AND ((d.status = 'PENDING' AND (d.next_attempt_at IS NULL OR d.next_attempt_at <= now()))
                        OR (d.status = 'RETRY_WAIT' AND d.next_attempt_at <= now()))
                      AND (current_event.ordering_key IS NULL OR NOT EXISTS (
                          SELECT 1
                          FROM deliveries earlier
                          JOIN events earlier_event ON earlier_event.id = earlier.event_id
                          WHERE earlier.endpoint_id = d.endpoint_id
                            AND earlier_event.ordering_key = current_event.ordering_key
                            AND (earlier_event.created_at, earlier_event.id, earlier.created_at, earlier.id)
                                < (current_event.created_at, current_event.id, d.created_at, d.id)
                            AND earlier.status NOT IN ('SUCCEEDED', 'DEAD')
                      ))
                    ORDER BY COALESCE(d.next_attempt_at, d.created_at), d.created_at, d.id
                    LIMIT GREATEST(0, tl.max_in_flight - COALESCE(active_counts.in_flight, 0))
                    FOR UPDATE OF d SKIP LOCKED
                ) candidate ON true
            ), candidates AS MATERIALIZED (
                SELECT id
                FROM per_tenant
                ORDER BY floor((tenant_position - 1)::numeric / scheduler_weight), tenant_id, tenant_position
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
                   ARRAY(SELECT encode(es.encrypted_secret, 'base64')
                    FROM endpoint_secrets es
                    WHERE es.endpoint_id = ep.id
                      AND es.retired_at IS NULL
                      AND (es.expires_at IS NULL OR es.expires_at > now())
                    ORDER BY es.created_at DESC
                   ) AS encrypted_endpoint_secrets
            FROM claimed c
            JOIN attempts a ON a.delivery_id = c.id
            JOIN endpoints ep ON ep.id = c.endpoint_id
            JOIN events e ON e.id = c.event_id
            """;

    private final JdbcTemplate jdbc;
    private final int maxAttempts;
    private final long leaseTimeoutMs;
    private final int quarantineEndpointThreshold;

    public DeliveryQueue(
            JdbcTemplate jdbc,
            @Value("${dakiya.worker.max-attempts:5}") int maxAttempts,
            @Value("${dakiya.worker.lease-timeout-ms:120000}") long leaseTimeoutMs,
            @Value("${dakiya.quarantine.endpoint-threshold:2}") int quarantineEndpointThreshold) {
        if (maxAttempts < 1 || leaseTimeoutMs < 1 || quarantineEndpointThreshold < 1) throw new IllegalArgumentException("Worker limits must be positive");
        this.jdbc = jdbc;
        this.maxAttempts = maxAttempts;
        this.leaseTimeoutMs = leaseTimeoutMs;
        this.quarantineEndpointThreshold = quarantineEndpointThreshold;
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
                decodeSecrets(rs.getArray("encrypted_endpoint_secrets")),
                rs.getInt("attempt_count"),
                rs.getString("url"),
                rs.getString("event_type"),
                rs.getString("payload"),
                rs.getInt("rate_limit_capacity"),
                rs.getDouble("rate_limit_per_second"),
                rs.getInt("concurrency_limit"),
                rs.getInt("retry_count")), batchSize, leaseTimeoutMs);
    }

    private List<byte[]> decodeSecrets(java.sql.Array values) throws java.sql.SQLException {
        if (values == null) throw new IllegalStateException("Endpoint has no active signing secret");
        Object[] encoded = (Object[]) values.getArray();
        List<byte[]> decoded = new java.util.ArrayList<>(encoded.length);
        // PostgreSQL wraps long base64 values, so the MIME decoder must ignore its line breaks.
        for (Object value : encoded) decoded.add(java.util.Base64.getMimeDecoder().decode(value.toString()));
        if (decoded.isEmpty()) throw new IllegalStateException("Endpoint has no active signing secret");
        return List.copyOf(decoded);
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
        // Serialize same-event outcomes so concurrent endpoint failures cannot miss the quarantine threshold.
        jdbc.queryForObject("SELECT id FROM events WHERE id = ? FOR UPDATE", UUID.class, delivery.eventId());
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
                SET finished_at = ?, status_code = ?, latency_ms = ?, error_type = ?, error_message = ?, failure_category = ?
                WHERE delivery_id = ? AND attempt_number = ? AND finished_at IS NULL
                """, Timestamp.from(Instant.now()), result.statusCode(), result.latencyMs(), result.errorType(),
                errorMessage, FailureClassifier.classify(result.statusCode(), result.errorType()),
                delivery.deliveryId(), delivery.attemptNumber());
        if (dead || result.statusCode() != null && (result.statusCode() == 400 || result.statusCode() == 422)
                && countPayloadFailures(delivery.eventId()) >= quarantineEndpointThreshold) {
            quarantine(delivery.eventId(), dead ? "DELIVERY_DEAD" : "PAYLOAD_REJECTED_BY_ENDPOINTS");
        }
        jdbc.update("""
                UPDATE deliveries d SET status = 'PAUSED', next_attempt_at = NULL
                FROM events e WHERE d.event_id = e.id AND d.id = ? AND e.quarantined_at IS NOT NULL
                  AND d.status IN ('PENDING', 'RETRY_WAIT')
                """, delivery.deliveryId());
        return true;
    }

    private int countPayloadFailures(UUID eventId) {
        Integer count = jdbc.queryForObject("""
                SELECT count(DISTINCT d.endpoint_id)
                FROM deliveries d JOIN delivery_attempts a ON a.delivery_id = d.id
                WHERE d.event_id = ? AND a.status_code IN (400, 422)
                """, Integer.class, eventId);
        return count == null ? 0 : count;
    }

    private void quarantine(UUID eventId, String reason) {
        jdbc.update("UPDATE events SET quarantined_at = COALESCE(quarantined_at, now()), quarantine_reason = COALESCE(quarantine_reason, ?) WHERE id = ?", reason, eventId);
        jdbc.update("UPDATE deliveries SET status = 'PAUSED', lease_until = NULL, lease_token = NULL WHERE event_id = ? AND status IN ('PENDING', 'RETRY_WAIT')", eventId);
    }
}
