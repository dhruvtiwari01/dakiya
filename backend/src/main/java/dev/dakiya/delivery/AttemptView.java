package dev.dakiya.delivery;

import java.time.Instant;
import java.util.UUID;

public record AttemptView(
        UUID id,
        int attemptNumber,
        Instant startedAt,
        Instant finishedAt,
        Integer statusCode,
        Long latencyMs,
        String errorType) {
}
