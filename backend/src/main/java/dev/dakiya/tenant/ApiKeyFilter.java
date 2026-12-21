package dev.dakiya.tenant;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.stereotype.Component;
import org.springframework.context.annotation.Profile;
import org.springframework.web.filter.OncePerRequestFilter;

@Component
@Profile("api")
public class ApiKeyFilter extends OncePerRequestFilter {
    private final ApiKeyService service;
    public ApiKeyFilter(ApiKeyService service) { this.service = service; }
    @Override protected boolean shouldNotFilter(HttpServletRequest request) { return request.getRequestURI().equals("/api/tenants") || request.getRequestURI().startsWith("/actuator/") || request.getRequestURI().startsWith("/swagger-ui") || request.getRequestURI().startsWith("/v3/api-docs"); }
    @Override protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain) throws ServletException, IOException {
        String header = request.getHeader("Authorization");
        String key = header != null && header.startsWith("Bearer ") ? header.substring(7) : null;
        var tenant = service.authenticate(key);
        if (tenant == null) { response.sendError(401, "A valid API key is required"); return; }
        TenantContext.set(tenant);
        try { chain.doFilter(request, response); } finally { TenantContext.clear(); }
    }
}
