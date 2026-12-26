package dev.dakiya.delivery;

import dev.dakiya.tenant.TenantContext;
import java.time.Instant;
import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@Profile("api")
@RequestMapping("/api/endpoints/{endpointId}/failure-breakdown")
public class FailureBreakdownController {
    private final FailureBreakdownService service;

    public FailureBreakdownController(FailureBreakdownService service) {
        this.service = service;
    }

    @GetMapping
    public FailureBreakdownService.Breakdown get(@PathVariable UUID endpointId,
            @RequestParam Instant from, @RequestParam Instant to) {
        return service.forEndpoint(TenantContext.requireTenantId(), endpointId, from, to);
    }
}
