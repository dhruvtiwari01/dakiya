package dev.dakiya.delivery;

import java.util.Locale;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

public enum DeliveryStatus {
    PENDING,
    PROCESSING,
    SUCCEEDED,
    RETRY_WAIT,
    DEAD,
    PAUSED,
    CANCELLED;

    public static DeliveryStatus parse(String value) {
        if (value == null || value.isBlank()) return null;
        try {
            return valueOf(value.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException invalidStatus) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unknown delivery status");
        }
    }
}
