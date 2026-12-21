package dev.dakiya.event;

import com.fasterxml.jackson.databind.JsonNode;
import dev.dakiya.tenant.TenantContext;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.context.annotation.Profile;

@RestController @RequestMapping("/api/events")
@Profile("api")
public class EventController {
    private final EventService service;
    public EventController(EventService service) { this.service=service; }
    @PostMapping @ResponseStatus(HttpStatus.ACCEPTED)
    public EventService.AcceptedEvent create(@RequestHeader("Idempotency-Key") @NotBlank @Size(max=200) String key, @Valid @RequestBody CreateEvent request) {
        return service.accept(TenantContext.requireTenantId(),key,request.eventType(),request.orderingKey(),request.payload());
    }
    public record CreateEvent(@NotBlank @Size(max=200) String eventType, @Size(max=200) String orderingKey, @NotNull JsonNode payload) { }
}
