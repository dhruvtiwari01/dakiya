package dev.dakiya.config;

import java.util.Arrays;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
@Profile("api")
public class CorsConfiguration implements WebMvcConfigurer {
    private final List<String> allowedOrigins;

    public CorsConfiguration(@Value("${dakiya.cors.allowed-origins:}") String origins,
            @Value("${dakiya.production-safety:false}") boolean productionSafety) {
        this.allowedOrigins = Arrays.stream(origins.split(",")).map(String::trim).filter(value -> !value.isEmpty()).toList();
        if (productionSafety && allowedOrigins.contains("*")) throw new IllegalStateException("CORS wildcard origins are not allowed in production");
    }

    @Override
    public void addCorsMappings(CorsRegistry registry) {
        if (allowedOrigins.isEmpty()) return;
        registry.addMapping("/api/**").allowedOrigins(allowedOrigins.toArray(String[]::new))
                .allowedMethods("GET", "POST", "PUT", "DELETE", "OPTIONS")
                .allowedHeaders("Authorization", "Content-Type", "Idempotency-Key")
                .exposedHeaders("Retry-After").maxAge(3600);
    }
}
