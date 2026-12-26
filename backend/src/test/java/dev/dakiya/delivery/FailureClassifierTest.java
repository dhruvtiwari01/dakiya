package dev.dakiya.delivery;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class FailureClassifierTest {
    @Test
    void mapsEveryRequiredFailureCategoryToAStaticFix() {
        assertEquals("DNS", FailureClassifier.classify(null, "DNS"));
        assertEquals("CONNECTION_REFUSED", FailureClassifier.classify(null, "CONNECTION_REFUSED"));
        assertEquals("TLS", FailureClassifier.classify(null, "TLS"));
        assertEquals("TIMEOUT", FailureClassifier.classify(null, "TIMEOUT"));
        assertEquals("REDIRECT", FailureClassifier.classify(302, "HTTP_REDIRECT"));
        assertEquals("BLOCKED_URL", FailureClassifier.classify(null, "UNSAFE_ENDPOINT"));
        assertEquals("HTTP_4XX", FailureClassifier.classify(422, "HTTP_4XX"));
        assertEquals("HTTP_429", FailureClassifier.classify(429, "HTTP_4XX"));
        assertEquals("HTTP_5XX", FailureClassifier.classify(503, "HTTP_5XX"));
        for (String category : new String[] {"DNS", "CONNECTION_REFUSED", "TLS", "TIMEOUT", "REDIRECT", "BLOCKED_URL", "HTTP_4XX", "HTTP_429", "HTTP_5XX"}) {
            assertFalse(FailureClassifier.suggestedFix(category).isBlank(), category);
        }
    }
}
