package dev.dakiya.signing;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class HmacSigner {
    private static final String ALGORITHM = "HmacSHA256";
    private final long toleranceSeconds;

    public HmacSigner(@Value("${dakiya.signing.timestamp-tolerance-seconds:300}") long toleranceSeconds) {
        if (toleranceSeconds < 0) throw new IllegalArgumentException("Signature timestamp tolerance must not be negative");
        this.toleranceSeconds = toleranceSeconds;
    }

    public String sign(byte[] secret, String timestamp, byte[] rawBody) {
        return "v1=" + HexFormat.of().formatHex(mac(secret, timestamp, rawBody));
    }

    public boolean verify(byte[] secret, String timestampHeader, byte[] rawBody, String signatureHeader, Instant now) {
        if (timestampHeader == null || signatureHeader == null || rawBody == null) return false;
        long timestamp;
        try {
            timestamp = Long.parseLong(timestampHeader);
        } catch (NumberFormatException invalidTimestamp) {
            return false;
        }
        long current = now.getEpochSecond();
        if (timestamp < current - toleranceSeconds || timestamp > current + toleranceSeconds) return false;

        byte[] expected = mac(secret, timestampHeader, rawBody);
        boolean matches = false;
        for (String value : signatureHeader.split(",")) {
            String candidate = value.trim();
            if (!candidate.startsWith("v1=")) continue;
            try {
                byte[] bytes = HexFormat.of().parseHex(candidate.substring(3));
                matches |= MessageDigest.isEqual(expected, bytes);
            } catch (IllegalArgumentException malformedHex) {
                // Ignore malformed versions so a later valid signature can still match during rotation.
            }
        }
        return matches;
    }

    private byte[] mac(byte[] secret, String timestamp, byte[] rawBody) {
        try {
            Mac mac = Mac.getInstance(ALGORITHM);
            mac.init(new SecretKeySpec(secret, ALGORITHM));
            mac.update(timestamp.getBytes(StandardCharsets.US_ASCII));
            mac.update((byte) '.');
            mac.update(rawBody);
            return mac.doFinal();
        } catch (Exception e) {
            throw new IllegalStateException("Could not calculate webhook signature", e);
        }
    }
}
