package dev.dakiya.worker;

import dev.dakiya.delivery.DeliveryResult;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AdaptiveConcurrency {
    private final JdbcTemplate jdbc;
    private final int successWindow;
    private final int maximum;

    public AdaptiveConcurrency(JdbcTemplate jdbc,
            @Value("${dakiya.concurrency.success-window:10}") int successWindow,
            @Value("${dakiya.concurrency.maximum:64}") int maximum) {
        if (successWindow < 1 || maximum < 1) throw new IllegalArgumentException("Concurrency settings must be positive");
        this.jdbc = jdbc; this.successWindow = successWindow; this.maximum = maximum;
    }

    @Transactional
    public void record(UUID endpointId, DeliveryResult result) {
        boolean congestion = result.statusCode() != null && (result.statusCode() == 429 || result.statusCode() >= 500)
                || "TIMEOUT".equals(result.errorType());
        if (congestion) {
            jdbc.update("UPDATE endpoints SET concurrency_limit = GREATEST(1, concurrency_limit / 2), concurrency_success_streak = 0 WHERE id = ?", endpointId);
        } else if (result.succeeded()) {
            jdbc.update("""
                    UPDATE endpoints SET
                      concurrency_limit = CASE WHEN concurrency_success_streak + 1 >= ? THEN LEAST(?, concurrency_limit + 1) ELSE concurrency_limit END,
                      concurrency_success_streak = CASE WHEN concurrency_success_streak + 1 >= ? THEN 0 ELSE concurrency_success_streak + 1 END
                    WHERE id = ?
                    """, successWindow, maximum, successWindow, endpointId);
        }
    }
}
