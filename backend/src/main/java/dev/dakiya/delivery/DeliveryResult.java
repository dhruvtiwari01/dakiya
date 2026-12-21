package dev.dakiya.delivery;

public record DeliveryResult(Integer statusCode, long latencyMs, String errorType, String errorMessage) {
    public boolean succeeded() {
        return statusCode != null && statusCode >= 200 && statusCode < 300;
    }
}
