package dev.dakiya.receiver;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

public final class InMemoryIdempotencyStore implements IdempotencyStore {
    private final ConcurrentHashMap<String, Instant> expiryByEventId = new ConcurrentHashMap<>();
    private final Duration expiry;
    private final Clock clock;

    public InMemoryIdempotencyStore(Duration expiry) {
        this(expiry, Clock.systemUTC());
    }

    public InMemoryIdempotencyStore(Duration expiry, Clock clock) {
        if (expiry == null || expiry.isZero() || expiry.isNegative() || clock == null) throw new IllegalArgumentException("Expiry and clock must be valid");
        this.expiry = expiry;
        this.clock = clock;
    }

    @Override
    public boolean rememberIfNew(String eventId) {
        if (eventId == null || eventId.isBlank()) return false;
        Instant now = clock.instant();
        if (expiryByEventId.size() > 1_000) expiryByEventId.entrySet().removeIf(entry -> !entry.getValue().isAfter(now));
        AtomicBoolean accepted = new AtomicBoolean();
        expiryByEventId.compute(eventId, (ignored, expiresAt) -> {
            if (expiresAt == null || !expiresAt.isAfter(now)) {
                accepted.set(true);
                return now.plus(expiry);
            }
            return expiresAt;
        });
        return accepted.get();
    }
}
