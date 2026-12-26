package dev.dakiya.delivery;

import dev.dakiya.tenant.TenantContext;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@Profile("api")
@RequestMapping("/api/dry-runs")
public class DryRunController {
    private final DryRunService service;

    public DryRunController(DryRunService service) {
        this.service = service;
    }

    @PostMapping
    public DryRunService.Report run(@Valid @RequestBody Request request) {
        return service.run(TenantContext.requireTenantId(),
                new DryRunRequest(request.testUrl(), request.eventIds(), request.eventType(), request.from(), request.to()));
    }

    public record Request(@NotBlank @Size(max = 2048) String testUrl, List<UUID> eventIds,
            String eventType, Instant from, Instant to) { }
}
