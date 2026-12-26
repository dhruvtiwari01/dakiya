package dev.dakiya.event;

import dev.dakiya.tenant.TenantContext;
import java.util.List;
import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@Profile("api")
@RequestMapping("/api/events/quarantined")
public class QuarantineController {
    private final QuarantineService service;

    public QuarantineController(QuarantineService service) {
        this.service = service;
    }

    @GetMapping
    public List<QuarantineService.QuarantinedEvent> list(@RequestParam(defaultValue = "50") int limit,
            @RequestParam(defaultValue = "0") int offset) {
        return service.list(TenantContext.requireTenantId(), limit, offset);
    }

    @PostMapping("/{eventId}/release")
    public ActionResult release(@PathVariable UUID eventId) {
        return new ActionResult(service.release(TenantContext.requireTenantId(), eventId));
    }

    @PostMapping("/{eventId}/discard")
    @ResponseStatus(HttpStatus.OK)
    public ActionResult discard(@PathVariable UUID eventId) {
        return new ActionResult(service.discard(TenantContext.requireTenantId(), eventId));
    }

    public record ActionResult(int deliveriesChanged) { }
}
