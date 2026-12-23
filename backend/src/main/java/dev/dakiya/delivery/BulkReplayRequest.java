package dev.dakiya.delivery;

import java.time.Instant;
import java.util.UUID;

public record BulkReplayRequest(
        String eventType,
        UUID endpointId,
        Instant from,
        Instant to,
        String status,
        Integer limit) {
}
