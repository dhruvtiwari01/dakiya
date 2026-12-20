package dev.dakiya.endpoint;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Base64;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class SecretCipher {
    private static final int NONCE_BYTES = 12;
    private final SecretKeySpec key;
    private final SecureRandom random = new SecureRandom();
    public SecretCipher(@Value("${dakiya.encryption-key:}") String encodedKey) {
        if (encodedKey == null || encodedKey.isBlank()) throw new IllegalStateException("DAKIYA_ENCRYPTION_KEY must be set");
        byte[] raw;
        try { raw = Base64.getDecoder().decode(encodedKey); }
        catch (IllegalArgumentException e) { throw new IllegalStateException("DAKIYA_ENCRYPTION_KEY must be base64", e); }
        if (raw.length != 32) throw new IllegalStateException("DAKIYA_ENCRYPTION_KEY must decode to 32 bytes");
        key = new SecretKeySpec(raw, "AES");
    }
    public byte[] encrypt(String plaintext) {
        try {
            byte[] nonce = new byte[NONCE_BYTES]; random.nextBytes(nonce);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(128, nonce));
            byte[] encrypted = cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));
            return ByteBuffer.allocate(nonce.length + encrypted.length).put(nonce).put(encrypted).array();
        } catch (Exception e) { throw new IllegalStateException("Could not encrypt endpoint secret", e); }
    }
    public String decrypt(byte[] stored) {
        try {
            ByteBuffer data = ByteBuffer.wrap(stored); byte[] nonce = new byte[NONCE_BYTES]; data.get(nonce);
            byte[] encrypted = new byte[data.remaining()]; data.get(encrypted);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(128, nonce));
            return new String(cipher.doFinal(encrypted), StandardCharsets.UTF_8);
        } catch (Exception e) { throw new IllegalStateException("Could not decrypt endpoint secret", e); }
    }
}
