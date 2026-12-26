package dev.dakiya.endpoint;

import dev.dakiya.tenant.TenantContext;
import dev.dakiya.circuitbreaker.EndpointCircuitBreaker;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.context.annotation.Profile;

@RestController @RequestMapping("/api/endpoints")
@Profile("api")
public class EndpointController {
    private final EndpointService service;
    private final EndpointCircuitBreaker circuitBreaker;
    public EndpointController(EndpointService service, EndpointCircuitBreaker circuitBreaker){this.service=service;this.circuitBreaker=circuitBreaker;}
    @PostMapping @ResponseStatus(HttpStatus.CREATED) public EndpointService.Created create(@Valid @RequestBody Create request){return service.create(TenantContext.requireTenantId(),request.url(),request.description(),request.rateLimitCapacity(),request.rateLimitPerSecond());}
    @GetMapping public List<EndpointService.View> list(){return service.list(TenantContext.requireTenantId());}
    @GetMapping("/{id}/health") public EndpointCircuitBreaker.Health health(@PathVariable UUID id){return circuitBreaker.health(TenantContext.requireTenantId(),id);}
    @PostMapping("/{id}/secrets/rotate") public EndpointService.Rotation rotateSecret(@PathVariable UUID id){return service.rotateSecret(TenantContext.requireTenantId(),id);}
    @GetMapping("/{id}/secrets") public List<EndpointService.SecretMetadata> secrets(@PathVariable UUID id){return service.secretMetadata(TenantContext.requireTenantId(),id);}
    @PostMapping("/{id}/secrets/{secretId}/retire") @ResponseStatus(HttpStatus.NO_CONTENT) public void retireSecret(@PathVariable UUID id,@PathVariable UUID secretId){service.retireSecret(TenantContext.requireTenantId(),id,secretId);}
    @PutMapping("/{id}") public EndpointService.View update(@PathVariable UUID id,@Valid @RequestBody Update request){return service.update(TenantContext.requireTenantId(),id,request.url(),request.description(),request.enabled(),request.rateLimitCapacity(),request.rateLimitPerSecond());}
    public record Create(@NotBlank @Size(max=2048) String url,@Size(max=500) String description,
            @Min(1) Integer rateLimitCapacity,@DecimalMin(value="0.000001") Double rateLimitPerSecond){}
    public record Update(@Size(max=2048) String url,@Size(max=500) String description,Boolean enabled,
            @Min(1) Integer rateLimitCapacity,@DecimalMin(value="0.000001") Double rateLimitPerSecond){}
}
