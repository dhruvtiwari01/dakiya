package dev.dakiya.tenant;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class TenantQuotaService {
    private final JdbcTemplate jdbc;
    private final int maxEndpoints;
    private final int maxEventsPerDay;
    private final int maxPayloadBytes;

    public TenantQuotaService(JdbcTemplate jdbc,
            @Value("${dakiya.demo.max-endpoints:3}") int maxEndpoints,
            @Value("${dakiya.demo.max-events-per-day:200}") int maxEventsPerDay,
            @Value("${dakiya.demo.max-payload-bytes:16384}") int maxPayloadBytes) {
        if (maxEndpoints < 1 || maxEventsPerDay < 1 || maxPayloadBytes < 1) throw new IllegalArgumentException("Demo quotas must be positive");
        this.jdbc = jdbc;
        this.maxEndpoints = maxEndpoints;
        this.maxEventsPerDay = maxEventsPerDay;
        this.maxPayloadBytes = maxPayloadBytes;
    }

    @Transactional
    public void lockAndCheckEndpoint(UUID tenantId) {
        TenantInfo tenant = lock(tenantId);
        if (tenant.demo() && jdbc.queryForObject("SELECT count(*) FROM endpoints WHERE tenant_id = ?", Integer.class, tenantId) >= maxEndpoints) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "Demo tenants can create up to " + maxEndpoints + " endpoints");
        }
    }

    @Transactional
    public void lockAndCheckEvent(UUID tenantId, int payloadBytes) {
        TenantInfo tenant = lock(tenantId);
        if (!tenant.demo()) return;
        if (payloadBytes > maxPayloadBytes) throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE,
                "Demo event payloads are limited to " + maxPayloadBytes + " bytes");
        Instant start = LocalDate.now(ZoneOffset.UTC).atStartOfDay().toInstant(ZoneOffset.UTC);
        Integer count = jdbc.queryForObject("SELECT count(*) FROM events WHERE tenant_id = ? AND created_at >= ?", Integer.class, tenantId, java.sql.Timestamp.from(start));
        if (count != null && count >= maxEventsPerDay) throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS,
                "Demo tenants can send up to " + maxEventsPerDay + " events per UTC day");
    }

    private TenantInfo lock(UUID tenantId) {
        TenantInfo row = jdbc.query("SELECT is_demo, expires_at FROM tenants WHERE id = ? FOR UPDATE",
                (rs, index) -> new TenantInfo(rs.getBoolean("is_demo"), rs.getTimestamp("expires_at") == null ? null : rs.getTimestamp("expires_at").toInstant()), tenantId)
                .stream().findFirst().orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        if (row.expiresAt() != null && !row.expiresAt().isAfter(Instant.now())) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "This demo tenant has expired");
        return row;
    }

    private record TenantInfo(boolean demo, Instant expiresAt) { }
}
