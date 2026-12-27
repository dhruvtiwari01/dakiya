package dev.dakiya.tenant;

import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import org.springframework.beans.factory.annotation.Value;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@Profile("api")
public class InboxController {
    private final InboxService inbox;
    private final int maxBodyBytes;
    public InboxController(InboxService inbox, @Value("${dakiya.inbox.max-body-bytes:65536}") int maxBodyBytes) {
        this.inbox = inbox;
        this.maxBodyBytes = maxBodyBytes;
    }

    @PostMapping("/inbox/{token}")
    @ResponseStatus(HttpStatus.OK)
    public Received receive(@PathVariable String token, HttpServletRequest request) throws IOException {
        Enumeration<String> names = request.getHeaderNames();
        Map<String, String> headers = new LinkedHashMap<>();
        while (names != null && names.hasMoreElements()) {
            String name = names.nextElement();
            if (name.length() <= 128) {
                String safeValue = switch (name.toLowerCase(java.util.Locale.ROOT)) {
                    case "authorization", "cookie", "set-cookie", "x-api-key" -> "[redacted]";
                    default -> request.getHeader(name);
                };
                headers.put(name, safeValue);
            }
        }
        byte[] body = request.getInputStream().readNBytes(maxBodyBytes + 1);
        inbox.receive(token, headers, body);
        return new Received(true);
    }

    @GetMapping("/api/inbox/url")
    public InboxService.InboxUrl url() { return inbox.url(TenantContext.requireTenantId()); }

    @GetMapping("/api/inbox")
    public List<InboxService.InboxRequest> list(@RequestParam(defaultValue = "50") int limit,
            @RequestParam(defaultValue = "0") int offset) {
        return inbox.list(TenantContext.requireTenantId(), limit, offset);
    }

    @PostMapping("/api/inbox/{requestId}/verify")
    public InboxService.Verification verify(@PathVariable UUID requestId, @RequestBody VerifyRequest body) {
        return inbox.verify(TenantContext.requireTenantId(), requestId, body.endpointId());
    }

    public record Received(boolean received) { }
    public record VerifyRequest(UUID endpointId) { }
}
