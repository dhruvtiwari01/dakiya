package dev.dakiya.receiver;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

public final class SignatureVerifier {
    public VerificationResult verify(List<String> secrets, String timestampHeader, String signatureHeader,
            byte[] rawBody, Duration tolerance) {
        return verify(secrets, timestampHeader, signatureHeader, rawBody, tolerance, Instant.now());
    }

    public VerificationResult verify(List<String> secrets, String timestampHeader, String signatureHeader,
            byte[] rawBody, Duration tolerance, Instant now) {
        if (secrets == null || secrets.isEmpty() || rawBody == null || tolerance == null || now == null || tolerance.isNegative()) {
            return VerificationResult.invalid(FailureReason.INVALID_INPUT);
        }
        long timestamp;
        try {
            timestamp = Long.parseLong(timestampHeader);
        } catch (RuntimeException invalidTimestamp) {
            return VerificationResult.invalid(FailureReason.INVALID_TIMESTAMP);
        }
        long difference;
        try {
            difference = Math.subtractExact(now.getEpochSecond(), timestamp);
        } catch (ArithmeticException overflow) {
            return VerificationResult.invalid(FailureReason.TIMESTAMP_OUTSIDE_TOLERANCE);
        }
        if (difference == Long.MIN_VALUE) return VerificationResult.invalid(FailureReason.TIMESTAMP_OUTSIDE_TOLERANCE);
        difference = Math.abs(difference);
        if (difference > tolerance.toSeconds()) return VerificationResult.invalid(FailureReason.TIMESTAMP_OUTSIDE_TOLERANCE);

        List<byte[]> candidates = parseSignatures(signatureHeader);
        if (candidates == null) return VerificationResult.invalid(FailureReason.MALFORMED_SIGNATURE);
        boolean matches = false;
        for (String secret : secrets) {
            if (secret == null) continue;
            byte[] expected;
            try {
                expected = mac(secret.getBytes(StandardCharsets.UTF_8), timestampHeader, rawBody);
            } catch (RuntimeException badSecret) {
                return VerificationResult.invalid(FailureReason.INVALID_INPUT);
            }
            for (byte[] candidate : candidates) matches |= MessageDigest.isEqual(expected, candidate);
        }
        return matches ? VerificationResult.success() : VerificationResult.invalid(FailureReason.SIGNATURE_MISMATCH);
    }

    private List<byte[]> parseSignatures(String header) {
        if (header == null || header.isBlank()) return null;
        List<byte[]> signatures = new ArrayList<>();
        for (String part : header.split(",")) {
            String value = part.trim();
            if (!value.startsWith("v1=")) continue;
            try {
                byte[] parsed = HexFormat.of().parseHex(value.substring(3));
                if (parsed.length == 32) signatures.add(parsed);
            } catch (IllegalArgumentException malformed) {
                // A malformed rotation member does not invalidate another well-formed member.
            }
        }
        return signatures.isEmpty() ? null : signatures;
    }

    private byte[] mac(byte[] secret, String timestamp, byte[] body) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret, "HmacSHA256"));
            mac.update(timestamp.getBytes(StandardCharsets.US_ASCII));
            mac.update((byte) '.');
            mac.update(body);
            return mac.doFinal();
        } catch (Exception failure) {
            throw new IllegalStateException(failure);
        }
    }

    public enum FailureReason { INVALID_INPUT, INVALID_TIMESTAMP, TIMESTAMP_OUTSIDE_TOLERANCE, MALFORMED_SIGNATURE, SIGNATURE_MISMATCH }
    public record VerificationResult(boolean valid, FailureReason reason) {
        private static VerificationResult success() { return new VerificationResult(true, null); }
        private static VerificationResult invalid(FailureReason reason) { return new VerificationResult(false, reason); }
    }
}
