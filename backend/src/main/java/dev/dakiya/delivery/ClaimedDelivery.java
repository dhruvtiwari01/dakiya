package dev.dakiya.delivery;

import java.util.UUID;

public record ClaimedDelivery(
        UUID deliveryId,
        UUID eventId,
        UUID endpointId,
        UUID leaseToken,
        byte[] encryptedEndpointSecret,
        int attemptNumber,
        String endpointUrl,
        String eventType,
        String payload,
        int rateLimitCapacity,
        double rateLimitPerSecond,
        int concurrencyLimit,
        int retryCount) {
}
