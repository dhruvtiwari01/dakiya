package dev.dakiya.delivery;

import dev.dakiya.endpoint.EndpointUrlValidator;
import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
public class DryRunService {
    private static final DefaultRedisScript<Long> RATE_LIMIT = new DefaultRedisScript<>("local n=redis.call('INCR',KEYS[1]); if n==1 then redis.call('EXPIRE',KEYS[1],60) end; return n", Long.class);
    private final JdbcTemplate jdbc;
    private final StringRedisTemplate redis;
    private final DeliverySender sender;
    private final EndpointUrlValidator urlValidator;
    private final int maxRunsPerMinute;
    private final SecureRandom random = new SecureRandom();

    public DryRunService(JdbcTemplate jdbc, StringRedisTemplate redis, DeliverySender sender,
            EndpointUrlValidator urlValidator,
            @Value("${dakiya.dry-run.max-per-minute:10}") int maxRunsPerMinute) {
        if (maxRunsPerMinute < 1) throw new IllegalArgumentException("Dry-run rate limit must be positive");
        this.jdbc = jdbc;
        this.redis = redis;
        this.sender = sender;
        this.urlValidator = urlValidator;
        this.maxRunsPerMinute = maxRunsPerMinute;
    }

    public Report run(UUID tenantId, DryRunRequest request) {
        if (request == null || request.testUrl() == null) throw badRequest("A test URL is required");
        try {
            urlValidator.validate(request.testUrl());
        } catch (IllegalArgumentException blocked) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Test URL is not permitted");
        }
        List<EventPayload> selected = select(tenantId, request);
        Long count = redis.execute(RATE_LIMIT, List.of("dakiya:dry-run:" + tenantId));
        if (count == null || count > maxRunsPerMinute) throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "Dry-run tenant rate limit exceeded");

        byte[] rawSecret = new byte[32];
        random.nextBytes(rawSecret);
        String secret = Base64.getUrlEncoder().withoutPadding().encodeToString(rawSecret);
        java.util.Arrays.fill(rawSecret, (byte) 0);
        UUID runId = UUID.randomUUID();
        jdbc.update("INSERT INTO dry_runs (id, tenant_id, event_count) VALUES (?, ?, ?)", runId, tenantId, selected.size());
        List<Result> results = new ArrayList<>(selected.size());
        for (EventPayload event : selected) {
            DeliveryResult sent = sender.sendDryRun(request.testUrl(), event.id(), event.payload(), secret);
            String category = FailureClassifier.classify(sent.statusCode(), sent.errorType());
            jdbc.update("""
                    INSERT INTO dry_run_results (id, dry_run_id, event_id, status_code, latency_ms, failure_category)
                    VALUES (?, ?, ?, ?, ?, ?)
                    """, UUID.randomUUID(), runId, event.id(), sent.statusCode(), sent.latencyMs(), category);
            results.add(new Result(event.id(), sent.statusCode(), sent.latencyMs(), category,
                    category == null ? null : FailureClassifier.suggestedFix(category)));
        }
        return new Report(runId, secret, results);
    }

    private List<EventPayload> select(UUID tenantId, DryRunRequest request) {
        List<Object> args = new ArrayList<>();
        StringBuilder sql = new StringBuilder("SELECT id, payload::text AS payload FROM events WHERE tenant_id = ?");
        args.add(tenantId);
        List<UUID> ids = request.eventIds() == null ? List.of() : request.eventIds().stream().distinct().toList();
        if (!ids.isEmpty()) {
            if (ids.size() > 50) throw badRequest("A dry run can include at most 50 events");
            sql.append(" AND id IN (").append(String.join(",", java.util.Collections.nCopies(ids.size(), "?"))).append(")");
            args.addAll(ids);
        } else {
            if (request.eventType() == null || request.eventType().isBlank()) throw badRequest("Supply event ids or an event type filter");
            sql.append(" AND event_type = ?");
            args.add(request.eventType());
            if (request.from() != null) { sql.append(" AND created_at >= ?"); args.add(Timestamp.from(request.from())); }
            if (request.to() != null) { sql.append(" AND created_at <= ?"); args.add(Timestamp.from(request.to())); }
            if (request.from() != null && request.to() != null && request.from().isAfter(request.to())) throw badRequest("from must not be after to");
        }
        sql.append(" ORDER BY created_at, id LIMIT 51");
        List<EventPayload> events = jdbc.query(sql.toString(), (rs, row) -> new EventPayload(rs.getObject("id", UUID.class), rs.getString("payload")), args.toArray());
        if (events.size() > 50) throw badRequest("A dry run can include at most 50 events");
        if (!ids.isEmpty() && events.size() != ids.size()) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        return events;
    }

    private ResponseStatusException badRequest(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }

    private record EventPayload(UUID id, String payload) { }
    public record Result(UUID eventId, Integer statusCode, long latencyMs, String failureCategory, String suggestedFix) { }
    public record Report(UUID id, String dryRunSecret, List<Result> results) { }
}
