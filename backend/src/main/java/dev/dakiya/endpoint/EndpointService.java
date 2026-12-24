package dev.dakiya.endpoint;

import dev.dakiya.tenant.*;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class EndpointService {
    private final EndpointRepository endpoints; private final EndpointSecretRepository secrets; private final TenantRepository tenants; private final SecretCipher cipher; private final EndpointUrlValidator validator;
    private final int defaultRateLimitCapacity;
    private final double defaultRateLimitPerSecond;
    public EndpointService(EndpointRepository endpoints, EndpointSecretRepository secrets, TenantRepository tenants,
            SecretCipher cipher, EndpointUrlValidator validator,
            @Value("${dakiya.rate-limit.default-capacity:100}") int defaultRateLimitCapacity,
            @Value("${dakiya.rate-limit.default-refill-per-second:10}") double defaultRateLimitPerSecond) {
        if (defaultRateLimitCapacity < 1 || !Double.isFinite(defaultRateLimitPerSecond) || defaultRateLimitPerSecond <= 0) throw new IllegalArgumentException("Default rate limit values must be positive");
        this.endpoints=endpoints; this.secrets=secrets; this.tenants=tenants; this.cipher=cipher; this.validator=validator;
        this.defaultRateLimitCapacity=defaultRateLimitCapacity; this.defaultRateLimitPerSecond=defaultRateLimitPerSecond;
    }
    @Transactional public Created create(UUID tenantId, String url, String description) {
        return create(tenantId, url, description, defaultRateLimitCapacity, defaultRateLimitPerSecond);
    }
    @Transactional public Created create(UUID tenantId, String url, String description, Integer capacity, Double perSecond) {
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
}
