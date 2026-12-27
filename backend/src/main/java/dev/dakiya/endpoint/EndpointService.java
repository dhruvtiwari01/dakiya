package dev.dakiya.endpoint;

import dev.dakiya.tenant.*;
import dev.dakiya.tenant.TenantQuotaService;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class EndpointService {
    private final EndpointRepository endpoints; private final EndpointSecretRepository secrets; private final TenantRepository tenants; private final SecretCipher cipher; private final EndpointUrlValidator validator; private final TenantQuotaService quotas;
    private final int defaultRateLimitCapacity;
    private final double defaultRateLimitPerSecond;
    private final long secretOverlapHours;
    public EndpointService(EndpointRepository endpoints, EndpointSecretRepository secrets, TenantRepository tenants,
            SecretCipher cipher, EndpointUrlValidator validator, TenantQuotaService quotas,
            @Value("${dakiya.rate-limit.default-capacity:100}") int defaultRateLimitCapacity,
            @Value("${dakiya.rate-limit.default-refill-per-second:10}") double defaultRateLimitPerSecond,
            @Value("${dakiya.secret-rotation.overlap-hours:24}") long secretOverlapHours) {
        if (defaultRateLimitCapacity < 1 || !Double.isFinite(defaultRateLimitPerSecond) || defaultRateLimitPerSecond <= 0) throw new IllegalArgumentException("Default rate limit values must be positive");
        if (secretOverlapHours < 1) throw new IllegalArgumentException("Secret overlap hours must be positive");
        this.endpoints=endpoints; this.secrets=secrets; this.tenants=tenants; this.cipher=cipher; this.validator=validator; this.quotas=quotas;
        this.defaultRateLimitCapacity=defaultRateLimitCapacity; this.defaultRateLimitPerSecond=defaultRateLimitPerSecond;
        this.secretOverlapHours=secretOverlapHours;
    }
    @Transactional public Created create(UUID tenantId, String url, String description) {
        return create(tenantId, url, description, defaultRateLimitCapacity, defaultRateLimitPerSecond);
    }
    @Transactional public Created create(UUID tenantId, String url, String description, Integer capacity, Double perSecond) {
        quotas.lockAndCheckEndpoint(tenantId);
        int bucketCapacity = capacity == null ? defaultRateLimitCapacity : capacity;
        double refill = perSecond == null ? defaultRateLimitPerSecond : perSecond;
        if (bucketCapacity < 1 || !Double.isFinite(refill) || refill <= 0) throw new IllegalArgumentException("Rate limit values must be positive");
        String normalized=validator.validate(url).toString();
        Tenant tenant=tenants.findById(tenantId).orElseThrow(); Endpoint endpoint=endpoints.save(new Endpoint(UUID.randomUUID(),tenant,normalized,description,bucketCapacity,refill));
        byte[] raw=new byte[32]; new java.security.SecureRandom().nextBytes(raw); String secret=Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
        secrets.save(new EndpointSecret(UUID.randomUUID(),endpoint,cipher.encrypt(secret)));
        return new Created(endpoint.getId(),endpoint.getUrl(),endpoint.getDescription(),endpoint.isEnabled(),secret);
    }
    @Transactional(readOnly=true) public List<View> list(UUID tenantId) { return endpoints.findAllByTenant_IdOrderByCreatedAtDesc(tenantId).stream().map(this::view).toList(); }
    @Transactional public View update(UUID tenantId, UUID id, String url, String description, Boolean enabled) {
        return update(tenantId, id, url, description, enabled, null, null);
    }
    @Transactional public View update(UUID tenantId, UUID id, String url, String description, Boolean enabled, Integer capacity, Double perSecond) {
        if (capacity != null && capacity < 1 || perSecond != null && (!Double.isFinite(perSecond) || perSecond <= 0)) throw new IllegalArgumentException("Rate limit values must be positive");
        Endpoint e=endpoints.findByIdAndTenant_Id(id,tenantId).orElseThrow(()->new NoSuchElementException("Endpoint not found"));
        String safe=url==null?e.getUrl():validator.validate(url).toString(); e.update(safe,description==null?e.getDescription():description,enabled==null?e.isEnabled():enabled,capacity,perSecond); return view(e);
    }
    private View view(Endpoint e) { return new View(e.getId(),e.getUrl(),e.getDescription(),e.isEnabled(),e.getRateLimitCapacity(),e.getRateLimitPerSecond()); }
    public record Created(UUID id,String url,String description,boolean enabled,String signingSecret) { }
    public record View(UUID id,String url,String description,boolean enabled,int rateLimitCapacity,double rateLimitPerSecond) { }

    @Transactional public Rotation rotateSecret(UUID tenantId, UUID endpointId) {
        Endpoint endpoint=endpoints.findByIdAndTenant_Id(endpointId,tenantId).orElseThrow(this::notFound);
        java.time.Instant expires=java.time.Instant.now().plus(java.time.Duration.ofHours(secretOverlapHours));
        for (EndpointSecret old : secrets.findAllByEndpoint_IdOrderByCreatedAtDesc(endpointId))
            if (old.getRetiredAt() == null && old.getExpiresAt() == null) old.expiresAt(expires);
        byte[] raw=new byte[32]; new java.security.SecureRandom().nextBytes(raw);
        String secret=Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
        secrets.save(new EndpointSecret(UUID.randomUUID(),endpoint,cipher.encrypt(secret)));
        return new Rotation(secret, expires);
    }
    @Transactional(readOnly=true) public List<SecretMetadata> secretMetadata(UUID tenantId, UUID endpointId) {
        if (endpoints.findByIdAndTenant_Id(endpointId,tenantId).isEmpty()) throw notFound();
        java.time.Instant now=java.time.Instant.now();
        return secrets.findAllByEndpoint_IdOrderByCreatedAtDesc(endpointId).stream().map(s -> new SecretMetadata(s.getId(),s.getCreatedAt(),s.getExpiresAt(),s.getRetiredAt()!=null?"RETIRED":s.getExpiresAt()!=null&&!s.getExpiresAt().isAfter(now)?"EXPIRED":"ACTIVE")).toList();
    }
    @Transactional public void retireSecret(UUID tenantId, UUID endpointId, UUID secretId) {
        if (endpoints.findByIdAndTenant_Id(endpointId,tenantId).isEmpty()) throw notFound();
        EndpointSecret secret=secrets.findById(secretId).filter(s -> s.getEndpoint().getId().equals(endpointId))
                .orElseThrow(()->new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.NOT_FOUND));
        if (secret.getExpiresAt() == null) throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.BAD_REQUEST, "Only an overlapping old secret can be retired early");
        secret.retire(java.time.Instant.now());
    }
    public record Rotation(String signingSecret, java.time.Instant overlapExpiresAt) { }
    public record SecretMetadata(UUID id,java.time.Instant createdAt,java.time.Instant expiresAt,String status) { }
    private org.springframework.web.server.ResponseStatusException notFound() {
        return new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.NOT_FOUND);
    }
}
