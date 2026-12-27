package dev.dakiya.tenant;

import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@Profile("api")
public class DemoTenantExpiryJob {
    private final DemoTenantService demos;
    public DemoTenantExpiryJob(DemoTenantService demos) { this.demos = demos; }

    @Scheduled(fixedDelayString = "${dakiya.demo.cleanup-interval-ms:60000}")
    public void cleanExpired() { demos.deleteExpired(); }
}
