package dev.dakiya.worker;

import java.time.Duration;
import java.util.concurrent.ThreadLocalRandom;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class RetryBackoff {
    private final long baseDelayMs;
    private final long maxDelayMs;
    private final int jitterPercent;

    public RetryBackoff(
            @Value("${dakiya.worker.retry-base-delay-ms:1000}") long baseDelayMs,
            @Value("${dakiya.worker.retry-max-delay-ms:60000}") long maxDelayMs,
            @Value("${dakiya.worker.retry-jitter-percent:20}") int jitterPercent) {
        if (baseDelayMs < 1 || maxDelayMs < baseDelayMs || jitterPercent < 0 || jitterPercent > 100) {
            throw new IllegalArgumentException("Retry backoff settings are invalid");
        }
        this.baseDelayMs = baseDelayMs;
        this.maxDelayMs = maxDelayMs;
        this.jitterPercent = jitterPercent;
    }

    public Duration delayForAttempt(int attemptNumber) {
        if (attemptNumber < 1) throw new IllegalArgumentException("Attempt number must be positive");
        int exponent = Math.min(attemptNumber - 1, 62);
        long exponential;
        try {
            exponential = Math.multiplyExact(baseDelayMs, 1L << exponent);
        } catch (ArithmeticException overflow) {
            exponential = maxDelayMs;
        }
        long capped = Math.min(exponential, maxDelayMs);
        long jitterLimit = capped * jitterPercent / 100;
        long jitter = jitterLimit == 0 ? 0 : ThreadLocalRandom.current().nextLong(jitterLimit + 1);
        return Duration.ofMillis(Math.min(maxDelayMs, capped + jitter));
    }
}
