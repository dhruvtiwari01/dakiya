package dev.dakiya.signing;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class HmacSignerTest {
    private static final byte[] SECRET = "whsec_stage3_known_test".getBytes(StandardCharsets.UTF_8);
    private static final String TIMESTAMP = "1700000000";
    private static final byte[] BODY = "{\"id\":7}".getBytes(StandardCharsets.UTF_8);
    private static final Instant NOW = Instant.ofEpochSecond(1_700_000_000L);

    @Test
    void fixedSecretTimestampAndBodyProduceKnownSignature() {
        HmacSigner signer = new HmacSigner(300);
        assertEquals("v1=8cb14147a71999b07235fc23c3b2047f2ff2cca1c34755a3899717e479c11fed",
                signer.sign(SECRET, TIMESTAMP, BODY));
    }

    @Test
    void verifierRejectsChangedBodyAndTimestamp() {
        HmacSigner signer = new HmacSigner(300);
        String signature = signer.sign(SECRET, TIMESTAMP, BODY);
        assertTrue(signer.verify(SECRET, TIMESTAMP, BODY, signature, NOW));
        assertFalse(signer.verify(SECRET, TIMESTAMP, "{\"id\":8}".getBytes(StandardCharsets.UTF_8), signature, NOW));
        assertFalse(signer.verify(SECRET, "1700000001", BODY, signature, NOW));
    }

    @Test
    void verifierAcceptsAnySupportedSignatureInRotationHeader() {
        HmacSigner signer = new HmacSigner(300);
        String signature = signer.sign(SECRET, TIMESTAMP, BODY);
        assertTrue(signer.verify(SECRET, TIMESTAMP, BODY, "v1=00," + signature, NOW));
    }
}
