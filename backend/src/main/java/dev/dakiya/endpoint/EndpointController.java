package dev.dakiya.endpoint;

import dev.dakiya.tenant.TenantContext;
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
    public EndpointController(EndpointService service){this.service=service;}
    @PostMapping @ResponseStatus(HttpStatus.CREATED) public EndpointService.Created create(@Valid @RequestBody Create request){return service.create(TenantContext.requireTenantId(),request.url(),request.description());}
    @GetMapping public List<EndpointService.View> list(){return service.list(TenantContext.requireTenantId());}
    @PutMapping("/{id}") public EndpointService.View update(@PathVariable UUID id,@RequestBody Update request){return service.update(TenantContext.requireTenantId(),id,request.url(),request.description(),request.enabled());}
    public record Create(@NotBlank @Size(max=2048) String url,@Size(max=500) String description){}
    public record Update(@Size(max=2048) String url,@Size(max=500) String description,Boolean enabled){}
}
