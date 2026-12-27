package dev.dakiya.delivery;

import java.time.Instant;
import java.util.UUID;

public record DeliverySummary(
        UUID id,
        UUID eventId,
        UUID endpointId,
        DeliveryStatus status,
        int attemptCount,
        Instant createdAt,
        Instant completedAt,
        UUID replayedFrom,
        String eventType,
        String endpointUrl) {
}
