package dev.dakiya.endpoint;

import dev.dakiya.tenant.*;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class EndpointService {
    private final EndpointRepository endpoints; private final EndpointSecretRepository secrets; private final TenantRepository tenants; private final SecretCipher cipher; private final EndpointUrlValidator validator;
    public EndpointService(EndpointRepository endpoints, EndpointSecretRepository secrets, TenantRepository tenants, SecretCipher cipher, EndpointUrlValidator validator) { this.endpoints=endpoints; this.secrets=secrets; this.tenants=tenants; this.cipher=cipher; this.validator=validator; }
    @Transactional public Created create(UUID tenantId, String url, String description) {
        String normalized=validator.validate(url).toString();
        Tenant tenant=tenants.findById(tenantId).orElseThrow(); Endpoint endpoint=endpoints.save(new Endpoint(UUID.randomUUID(),tenant,normalized,description));
        byte[] raw=new byte[32]; new java.security.SecureRandom().nextBytes(raw); String secret=Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
        secrets.save(new EndpointSecret(UUID.randomUUID(),endpoint,cipher.encrypt(secret)));
        return new Created(endpoint.getId(),endpoint.getUrl(),endpoint.getDescription(),endpoint.isEnabled(),secret);
    }
    @Transactional(readOnly=true) public List<View> list(UUID tenantId) { return endpoints.findAllByTenant_IdOrderByCreatedAtDesc(tenantId).stream().map(this::view).toList(); }
    @Transactional public View update(UUID tenantId, UUID id, String url, String description, Boolean enabled) {
        Endpoint e=endpoints.findByIdAndTenant_Id(id,tenantId).orElseThrow(()->new NoSuchElementException("Endpoint not found"));
        String safe=url==null?e.getUrl():validator.validate(url).toString(); e.update(safe,description==null?e.getDescription():description,enabled==null?e.isEnabled():enabled); return view(e);
    }
    private View view(Endpoint e) { return new View(e.getId(),e.getUrl(),e.getDescription(),e.isEnabled()); }
    public record Created(UUID id,String url,String description,boolean enabled,String signingSecret) { }
    public record View(UUID id,String url,String description,boolean enabled) { }
}
