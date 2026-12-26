package dev.dakiya.delivery;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
public class FailureBreakdownService {
    private final JdbcTemplate jdbc;

    public FailureBreakdownService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Breakdown forEndpoint(UUID tenantId, UUID endpointId, Instant from, Instant to) {
        if (from == null || to == null || from.isAfter(to)) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "A valid from/to window is required");
        Integer owned = jdbc.queryForObject("SELECT count(*) FROM endpoints WHERE id = ? AND tenant_id = ?", Integer.class, endpointId, tenantId);
        if (owned == null || owned == 0) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        List<CategoryCount> counts = jdbc.query("""
                SELECT a.failure_category, count(*) AS failures
                FROM delivery_attempts a JOIN deliveries d ON d.id = a.delivery_id
                JOIN endpoints ep ON ep.id = d.endpoint_id
                WHERE ep.id = ? AND ep.tenant_id = ? AND a.failure_category IS NOT NULL
                  AND a.finished_at >= ? AND a.finished_at <= ?
                GROUP BY a.failure_category ORDER BY failures DESC, a.failure_category
                """, (rs, row) -> new CategoryCount(rs.getString("failure_category"), rs.getLong("failures")),
                endpointId, tenantId, Timestamp.from(from), Timestamp.from(to));
        CategoryCount mostCommon = counts.isEmpty() ? null : counts.getFirst();
        return new Breakdown(endpointId, from, to, counts,
                mostCommon == null ? null : mostCommon.category(),
                mostCommon == null ? null : FailureClassifier.suggestedFix(mostCommon.category()));
    }

    public record CategoryCount(String category, long count) { }
    public record Breakdown(UUID endpointId, Instant from, Instant to, List<CategoryCount> categories,
            String mostCommonCategory, String suggestedFix) { }
}
