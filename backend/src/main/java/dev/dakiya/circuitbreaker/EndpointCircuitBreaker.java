package dev.dakiya.circuitbreaker;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.NOT_FOUND;

@Service
public class EndpointCircuitBreaker {
    private final JdbcTemplate jdbc;
    private final int failureThreshold;
    private final long openDurationMs;
    private final long probeLeaseMs;

    public EndpointCircuitBreaker(JdbcTemplate jdbc,
            @Value("${dakiya.circuit-breaker.failure-threshold:5}") int failureThreshold,
            @Value("${dakiya.circuit-breaker.open-duration-ms:30000}") long openDurationMs,
            @Value("${dakiya.circuit-breaker.probe-lease-ms:120000}") long probeLeaseMs) {
        if (failureThreshold < 1 || openDurationMs < 1 || probeLeaseMs < 1) {
            throw new IllegalArgumentException("Circuit breaker settings must be positive");
        }
        this.jdbc = jdbc;
        this.failureThreshold = failureThreshold;
        this.openDurationMs = openDurationMs;
        this.probeLeaseMs = probeLeaseMs;
    }

    @Transactional
    public Permit acquire(UUID endpointId) {
        jdbc.update("INSERT INTO endpoint_circuit_breakers (endpoint_id) VALUES (?) ON CONFLICT (endpoint_id) DO NOTHING", endpointId);
        State row = jdbc.queryForObject("""
                SELECT state, opened_until, probe_until
                FROM endpoint_circuit_breakers WHERE endpoint_id = ? FOR UPDATE
                """, (rs, index) -> new State(rs.getString("state"),
                rs.getTimestamp("opened_until") == null ? null : rs.getTimestamp("opened_until").toInstant(),
                rs.getTimestamp("probe_until") == null ? null : rs.getTimestamp("probe_until").toInstant()), endpointId);
        Instant now = Instant.now();
        if (row.name().equals("CLOSED")) return new Permit(true, false, null);
        if (row.name().equals("OPEN") && row.openedUntil() != null && row.openedUntil().isAfter(now)) {
            return new Permit(false, false, row.openedUntil());
        }
        if (row.name().equals("HALF_OPEN") && row.probeUntil() != null && row.probeUntil().isAfter(now)) {
            return new Permit(false, false, now.plusMillis(100));
        }
        Instant probeUntil = now.plusMillis(probeLeaseMs);
        jdbc.update("""
                UPDATE endpoint_circuit_breakers
                SET state = 'HALF_OPEN', probe_until = ?, updated_at = now()
                WHERE endpoint_id = ?
                """, Timestamp.from(probeUntil), endpointId);
        return new Permit(true, true, null);
    }

    @Transactional
    public void record(UUID endpointId, Permit permit, boolean succeeded) {
        if (succeeded) {
            jdbc.update("""
                    UPDATE endpoint_circuit_breakers
                    SET state = 'CLOSED', consecutive_failures = 0, opened_until = NULL,
                        probe_until = NULL, updated_at = now()
                    WHERE endpoint_id = ? AND (? OR state = 'CLOSED')
                    """, endpointId, permit.probe());
            return;
        }
        jdbc.update("""
                UPDATE endpoint_circuit_breakers
                SET consecutive_failures = CASE WHEN ? THEN GREATEST(1, consecutive_failures + 1) ELSE consecutive_failures + 1 END,
                    state = CASE WHEN ? OR consecutive_failures + 1 >= ? THEN 'OPEN' ELSE 'CLOSED' END,
                    opened_until = CASE WHEN ? OR consecutive_failures + 1 >= ? THEN now() + (? * interval '1 millisecond') ELSE NULL END,
                    probe_until = NULL, updated_at = now()
                WHERE endpoint_id = ? AND (? OR state = 'CLOSED')
                """, permit.probe(), permit.probe(), failureThreshold, permit.probe(), failureThreshold, openDurationMs,
                endpointId, permit.probe());
    }

    @Transactional
    public void releaseProbe(UUID endpointId, Permit permit) {
        if (!permit.probe()) return;
        jdbc.update("""
                UPDATE endpoint_circuit_breakers
                SET state = 'OPEN', opened_until = now(), probe_until = NULL, updated_at = now()
                WHERE endpoint_id = ? AND state = 'HALF_OPEN'
                """, endpointId);
    }

    @Transactional(readOnly = true)
    public Health health(UUID tenantId, UUID endpointId) {
        List<Health> rows = jdbc.query("""
                SELECT ep.id, ep.concurrency_limit, COALESCE(cb.state, 'CLOSED') AS state,
                       COALESCE(cb.consecutive_failures, 0) AS consecutive_failures,
                       cb.opened_until, cb.probe_until
                FROM endpoints ep
                LEFT JOIN endpoint_circuit_breakers cb ON cb.endpoint_id = ep.id
                WHERE ep.id = ? AND ep.tenant_id = ?
                """, (rs, index) -> new Health(rs.getObject("id", UUID.class), rs.getInt("concurrency_limit"), rs.getString("state"),
                rs.getInt("consecutive_failures"),
                rs.getTimestamp("opened_until") == null ? null : rs.getTimestamp("opened_until").toInstant(),
                rs.getTimestamp("probe_until") == null ? null : rs.getTimestamp("probe_until").toInstant()), endpointId, tenantId);
        if (rows.isEmpty()) throw new ResponseStatusException(NOT_FOUND);
        return rows.getFirst();
    }

    public record Permit(boolean allowed, boolean probe, Instant retryAt) { }
    public record Health(UUID endpointId, int concurrencyLimit, String state, int consecutiveFailures, Instant openedUntil, Instant probeUntil) { }
    private record State(String name, Instant openedUntil, Instant probeUntil) { }
}
