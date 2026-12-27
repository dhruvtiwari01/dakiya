package dev.dakiya.tenant;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@Profile("api")
@RequestMapping("/api/demo-tenants")
public class DemoTenantController {
    private final DemoTenantService demos;

    public DemoTenantController(DemoTenantService demos) { this.demos = demos; }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public DemoTenantService.Created create(HttpServletRequest request) {
        return demos.create(request.getRemoteAddr());
    }
}
