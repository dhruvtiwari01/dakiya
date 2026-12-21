package dev.dakiya.worker;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class RetryBackoffTest {
    @Test
    void appliesPositiveJitterWithinConfiguredRangeAndCapsDelay() {
        RetryBackoff backoff = new RetryBackoff(100, 500, 20);
        for (int i = 0; i < 50; i++) {
            long first = backoff.delayForAttempt(1).toMillis();
            long second = backoff.delayForAttempt(2).toMillis();
            assertTrue(first >= 100 && first <= 120);
            assertTrue(second >= 200 && second <= 240);
            assertTrue(backoff.delayForAttempt(10).toMillis() <= 500);
        }
    }
}
