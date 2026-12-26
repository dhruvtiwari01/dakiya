package dev.dakiya.delivery;

import java.util.Map;

public final class FailureClassifier {
    private static final Map<String, String> FIXES = Map.of(
            "DNS", "Check the endpoint hostname and its DNS records.",
            "CONNECTION_REFUSED", "Confirm the receiver is listening and its firewall allows connections.",
            "TLS", "Check the receiver certificate, hostname, and supported TLS configuration.",
            "TIMEOUT", "Check receiver latency and increase its capacity or timeout if appropriate.",
            "REDIRECT", "Configure the endpoint URL to the final HTTPS destination; redirects are not followed.",
            "BLOCKED_URL", "Use a publicly routable destination URL that passes endpoint security checks.",
            "HTTP_4XX", "Check the request schema and receiver authorization; correct the client request.",
            "HTTP_429", "Reduce delivery pressure or configure the receiver's Retry-After response.",
            "HTTP_5XX", "Inspect receiver health and logs, then restore the service before retrying.");

    private FailureClassifier() { }

    public static String classify(Integer statusCode, String errorType) {
        if (statusCode != null) {
            if (statusCode == 429) return "HTTP_429";
            if (statusCode >= 300 && statusCode < 400) return "REDIRECT";
            if (statusCode >= 400 && statusCode < 500) return "HTTP_4XX";
            if (statusCode >= 500) return "HTTP_5XX";
        }
        if (errorType == null) return null;
        return switch (errorType) {
            case "DNS" -> "DNS";
            case "CONNECTION_REFUSED" -> "CONNECTION_REFUSED";
            case "TLS" -> "TLS";
            case "TIMEOUT" -> "TIMEOUT";
            case "UNSAFE_ENDPOINT" -> "BLOCKED_URL";
            default -> "CONNECTION_REFUSED";
        };
    }

    public static String suggestedFix(String category) {
        return FIXES.get(category);
    }
}
