package dev.dakiya.receiver;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ReceiverSdkTest {
    private final SignatureVerifier verifier = new SignatureVerifier();

    @Test
    void verifiesTheSamePublishedVectorAsTheBackend() throws Exception {
        Vector vector = vector();
        var result = verifier.verify(List.of(vector.secret()), vector.timestamp(), vector.signature(), vector.body().getBytes(StandardCharsets.UTF_8),
                Duration.ofSeconds(300), Instant.ofEpochSecond(Long.parseLong(vector.timestamp())));
        assertTrue(result.valid());
        assertNull(result.reason());
    }

    @Test
    void rejectsTamperedBodyAndTimestamp() throws Exception {
        Vector vector = vector();
        byte[] body = vector.body().getBytes(StandardCharsets.UTF_8);
        assertEquals(SignatureVerifier.FailureReason.SIGNATURE_MISMATCH,
                verifier.verify(List.of(vector.secret()), vector.timestamp(), vector.signature(),
                        "tampered".getBytes(StandardCharsets.UTF_8), Duration.ofSeconds(300), Instant.ofEpochSecond(1_700_000_000)).reason());
        assertEquals(SignatureVerifier.FailureReason.SIGNATURE_MISMATCH,
                verifier.verify(List.of(vector.secret()), "1700000001", vector.signature(), body,
                        Duration.ofSeconds(300), Instant.ofEpochSecond(1_700_000_001)).reason());
    }

    @Test
    void rejectsStaleAndFutureTimestamps() {
        Instant now = Instant.parse("2026-12-26T00:00:00Z");
        assertEquals(SignatureVerifier.FailureReason.TIMESTAMP_OUTSIDE_TOLERANCE,
                verifier.verify(List.of("secret"), Long.toString(now.minusSeconds(301).getEpochSecond()), "v1=00", new byte[0], Duration.ofSeconds(300), now).reason());
        assertEquals(SignatureVerifier.FailureReason.TIMESTAMP_OUTSIDE_TOLERANCE,
                verifier.verify(List.of("secret"), Long.toString(now.plusSeconds(301).getEpochSecond()), "v1=00", new byte[0], Duration.ofSeconds(300), now).reason());
    }

    @Test
    void acceptsAnyMatchingRotationSignatureAndReportsMalformedHeaders() throws Exception {
        String timestamp = "1700000000";
        byte[] body = "{}".getBytes(StandardCharsets.UTF_8);
        byte[] vectorBody = vector().body().getBytes(StandardCharsets.UTF_8);
        String valid = "v1=be8d1de1196c2df12ee7b2f8c3116a380cd66413721548d05ca049c2b89b8934";
        assertTrue(verifier.verify(List.of("wrong-secret", "stage5d-vector-secret"), timestamp, "v1=not-hex," + valid,
                vectorBody, Duration.ofSeconds(300), Instant.ofEpochSecond(1_700_000_000)).valid());
        assertEquals(SignatureVerifier.FailureReason.MALFORMED_SIGNATURE,
                verifier.verify(List.of("secret"), timestamp, "bad,v1=not-hex", body, Duration.ofSeconds(300), Instant.ofEpochSecond(1_700_000_000)).reason());
        assertEquals(SignatureVerifier.FailureReason.MALFORMED_SIGNATURE,
                verifier.verify(List.of("secret"), timestamp, "v1=00", body, Duration.ofSeconds(300), Instant.ofEpochSecond(1_700_000_000)).reason());
    }

    @Test
    void idempotencyStoreIgnoresDuplicatesAndAcceptsAfterExpiry() {
        MutableClock clock = new MutableClock(Instant.parse("2026-12-26T00:00:00Z"));
        IdempotencyStore store = new InMemoryIdempotencyStore(Duration.ofSeconds(30), clock);
        assertTrue(store.rememberIfNew("event-1"));
        assertFalse(store.rememberIfNew("event-1"));
        clock.advance(Duration.ofSeconds(31));
        assertTrue(store.rememberIfNew("event-1"));
    }

    private Vector vector() throws Exception {
        String json = Files.readString(Path.of("..", "..", "docs", "api", "signature-test-vectors.json"));
        return new Vector(field(json, "secret"), field(json, "timestamp"), field(json, "body"), field(json, "signature"));
    }

    private String field(String json, String name) {
        Matcher matcher = Pattern.compile("\"" + name + "\"\\s*:\\s*\"((?:\\\\.|[^\"\\\\])*)\"").matcher(json);
        if (!matcher.find()) throw new IllegalStateException("Signature test vector field missing: " + name);
        return matcher.group(1).replace("\\\"", "\"").replace("\\\\", "\\");
    }

    private record Vector(String secret, String timestamp, String body, String signature) { }

    private static final class MutableClock extends Clock {
        private final AtomicReference<Instant> now;
        private MutableClock(Instant initial) { now = new AtomicReference<>(initial); }
        private void advance(Duration duration) { now.updateAndGet(value -> value.plus(duration)); }
        @Override public ZoneId getZone() { return ZoneId.of("UTC"); }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return now.get(); }
    }
}
