package dev.dakiya.tenant;

import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ApiKeyService {
    private final ApiKeyRepository keys;
    private final TenantRepository tenants;
    private final SecureRandom random = new SecureRandom();

    public ApiKeyService(ApiKeyRepository keys, TenantRepository tenants) { this.keys = keys; this.tenants = tenants; }

    @Transactional
    public CreatedTenant createTenant(String name) {
        Tenant tenant = tenants.save(new Tenant(UUID.randomUUID(), name, Instant.now(), false, null,
                Base64.getUrlEncoder().withoutPadding().encodeToString(random.generateSeed(24))));
        byte[] raw = new byte[32];
        random.nextBytes(raw);
        String secret = "dk_" + Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
        keys.save(new ApiKey(UUID.randomUUID(), tenant, hash(secret), "default", Instant.now()));
        return new CreatedTenant(tenant.getId(), tenant.getName(), secret);
    }

    @Transactional
    public CreatedDemoTenant createDemoTenant(Instant expiresAt) {
        byte[] token = new byte[24];
        random.nextBytes(token);
        String inboxToken = Base64.getUrlEncoder().withoutPadding().encodeToString(token);
        Tenant tenant = tenants.save(new Tenant(UUID.randomUUID(), "Dakiya demo", Instant.now(), true, expiresAt, inboxToken));
        byte[] raw = new byte[32];
        random.nextBytes(raw);
        String secret = "dk_" + Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
        keys.save(new ApiKey(UUID.randomUUID(), tenant, hash(secret), "demo", Instant.now()));
        return new CreatedDemoTenant(tenant.getId(), tenant.getName(), secret, expiresAt, inboxToken);
    }

    @Transactional(readOnly = true)
    public UUID authenticate(String presented) {
        if (presented == null || presented.isBlank()) return null;
        return keys.findByKeyHashAndRevokedAtIsNull(hash(presented))
                .filter(key -> key.getTenant().getExpiresAt() == null || key.getTenant().getExpiresAt().isAfter(Instant.now()))
                .map(key -> key.getTenant().getId()).orElse(null);
    }

    private byte[] hash(String key) {
        try { return MessageDigest.getInstance("SHA-256").digest(key.getBytes(java.nio.charset.StandardCharsets.UTF_8)); }
        catch (java.security.NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }
    public record CreatedTenant(UUID id, String name, String apiKey) { }
    public record CreatedDemoTenant(UUID id, String name, String apiKey, Instant expiresAt, String inboxToken) { }
}
