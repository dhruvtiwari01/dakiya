package dev.dakiya.metrics;

import dev.dakiya.tenant.TenantContext;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@Profile("api")
@RequestMapping("/api/summary")
public class TenantSummaryController {
    private final TenantSummaryService summaries;
    public TenantSummaryController(TenantSummaryService summaries) { this.summaries = summaries; }
    @GetMapping public TenantSummaryService.Summary get() { return summaries.get(TenantContext.requireTenantId()); }
}
