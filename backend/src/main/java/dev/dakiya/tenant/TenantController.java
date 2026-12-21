package dev.dakiya.tenant;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.context.annotation.Profile;

@RestController @RequestMapping("/api/tenants")
@Profile("api")
public class TenantController {
    private final ApiKeyService keys;
    public TenantController(ApiKeyService keys) { this.keys = keys; }
    @PostMapping @ResponseStatus(HttpStatus.CREATED)
    public ApiKeyService.CreatedTenant create(@Valid @RequestBody CreateTenant request) { return keys.createTenant(request.name()); }
    public record CreateTenant(@NotBlank @Size(max=200) String name) { }
}
