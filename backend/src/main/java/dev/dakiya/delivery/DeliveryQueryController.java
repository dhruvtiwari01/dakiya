package dev.dakiya.delivery;

import dev.dakiya.tenant.TenantContext;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@Profile("api")
@RequestMapping("/api")
public class DeliveryQueryController {
    private final DeliveryQueryService service;

    public DeliveryQueryController(DeliveryQueryService service) {
        this.service = service;
    }

    @GetMapping("/events/{eventId}/deliveries")
    public Page<DeliverySummary> byEvent(@PathVariable UUID eventId,
            @RequestParam(required = false) String status,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return service.byEvent(TenantContext.requireTenantId(), eventId, DeliveryStatus.parse(status), page, size);
    }

    @GetMapping("/endpoints/{endpointId}/deliveries")
    public Page<DeliverySummary> byEndpoint(@PathVariable UUID endpointId,
            @RequestParam(required = false) String status,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return service.byEndpoint(TenantContext.requireTenantId(), endpointId, DeliveryStatus.parse(status), page, size);
    }

    @GetMapping("/deliveries/dead-letters")
    public Page<DeliverySummary> deadLetters(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return service.deadLetters(TenantContext.requireTenantId(), page, size);
    }

    @GetMapping("/deliveries")
    public Page<DeliverySummary> all(
            @RequestParam(required = false) String status,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return service.all(TenantContext.requireTenantId(), DeliveryStatus.parse(status), page, size);
    }

    @GetMapping("/deliveries/{deliveryId}")
    public DeliveryDetail get(@PathVariable UUID deliveryId) {
        return service.get(TenantContext.requireTenantId(), deliveryId);
    }
}
