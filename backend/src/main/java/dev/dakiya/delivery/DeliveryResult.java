package dev.dakiya.delivery;

import java.time.Instant;

public record DeliveryResult(Integer statusCode, long latencyMs, String errorType, String errorMessage, Instant retryAfter) {
    public boolean succeeded() {
        return statusCode != null && statusCode >= 200 && statusCode < 300;
    }
}
