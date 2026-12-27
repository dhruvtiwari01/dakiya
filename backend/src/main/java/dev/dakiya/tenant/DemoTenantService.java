package dev.dakiya.tenant;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class DemoTenantService {
    private static final DefaultRedisScript<Long> RATE = new DefaultRedisScript<>(
            "local count=redis.call('INCR',KEYS[1]); if count==1 then redis.call('EXPIRE',KEYS[1],ARGV[1]) end; return count", Long.class);
    private final JdbcTemplate jdbc;
    private final StringRedisTemplate redis;
    private final ApiKeyService keys;
    private final int maxLive;
    private final int creationsPerIp;
    private final Duration rateWindow;
    private final String inboxBaseUrl;

    public DemoTenantService(JdbcTemplate jdbc, StringRedisTemplate redis, ApiKeyService keys,
            @Value("${dakiya.demo.max-live-tenants:500}") int maxLive,
            @Value("${dakiya.demo.creations-per-ip:5}") int creationsPerIp,
            @Value("${dakiya.demo.creation-window-seconds:3600}") long windowSeconds,
            @Value("${dakiya.inbox.base-url:http://localhost:8080}") String inboxBaseUrl) {
        if (maxLive < 1 || creationsPerIp < 1 || windowSeconds < 1) throw new IllegalArgumentException("Demo tenant limits must be positive");
        this.jdbc = jdbc; this.redis = redis; this.keys = keys; this.maxLive = maxLive;
        this.creationsPerIp = creationsPerIp; this.rateWindow = Duration.ofSeconds(windowSeconds);
        this.inboxBaseUrl = inboxBaseUrl.replaceAll("/+$", "");
    }

    @Transactional
    public Created create(String remoteAddress) {
        String rateKey = "dakiya:demo-create:ip:" + digest(remoteAddress == null ? "unknown" : remoteAddress);
        Long count = redis.execute(RATE, java.util.List.of(rateKey), Long.toString(rateWindow.toSeconds()));
        if (count == null || count > creationsPerIp) throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "Demo creation rate limit reached for this IP");
        jdbc.execute("SELECT pg_advisory_xact_lock(8204153777)");
        Integer live = jdbc.queryForObject("SELECT count(*) FROM tenants WHERE is_demo = TRUE AND expires_at > now()", Integer.class);
        if (live != null && live >= maxLive) throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "The live demo is at capacity; try again later");
        Instant expiresAt = Instant.now().plus(Duration.ofHours(24));
        var created = keys.createDemoTenant(expiresAt);
        return new Created(created.id(), created.name(), created.apiKey(), expiresAt, inboxBaseUrl + "/inbox/" + created.inboxToken());
    }

    @Transactional
    public int deleteExpired() {
        java.util.List<java.util.UUID> expired = jdbc.query("SELECT id FROM tenants WHERE is_demo = TRUE AND expires_at <= now() ORDER BY expires_at LIMIT 100 FOR UPDATE SKIP LOCKED",
                (rs, row) -> rs.getObject("id", java.util.UUID.class));
        for (var id : expired) {
            jdbc.update("DELETE FROM delivery_attempts WHERE delivery_id IN (SELECT d.id FROM deliveries d JOIN events e ON e.id=d.event_id WHERE e.tenant_id=?)", id);
            jdbc.update("DELETE FROM deliveries WHERE event_id IN (SELECT id FROM events WHERE tenant_id=?)", id);
            jdbc.update("DELETE FROM dry_runs WHERE tenant_id=?", id);
            jdbc.update("DELETE FROM inbox_requests WHERE tenant_id=?", id);
            jdbc.update("DELETE FROM endpoint_circuit_breakers WHERE endpoint_id IN (SELECT id FROM endpoints WHERE tenant_id=?)", id);
            jdbc.update("DELETE FROM endpoint_secrets WHERE endpoint_id IN (SELECT id FROM endpoints WHERE tenant_id=?)", id);
            jdbc.update("DELETE FROM endpoints WHERE tenant_id=?", id);
            jdbc.update("DELETE FROM events WHERE tenant_id=?", id);
            jdbc.update("DELETE FROM api_keys WHERE tenant_id=?", id);
            jdbc.update("DELETE FROM tenants WHERE id=?", id);
        }
        return expired.size();
    }

    private String digest(String value) {
        try { return java.util.HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8))); }
        catch (java.security.NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }

    public record Created(java.util.UUID id, String name, String apiKey, Instant expiresAt, String inboxUrl) { }
}
