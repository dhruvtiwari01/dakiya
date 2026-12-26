package dev.dakiya.endpoint;

import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@Profile("worker")
public class ExpiredEndpointSecretJob {
    private final JdbcTemplate jdbc;

    public ExpiredEndpointSecretJob(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Scheduled(fixedDelayString = "${dakiya.secret-rotation.retire-poll-ms:60000}")
    public void retireExpired() {
        jdbc.update("UPDATE endpoint_secrets SET retired_at = now() WHERE retired_at IS NULL AND expires_at <= now()");
    }
}
