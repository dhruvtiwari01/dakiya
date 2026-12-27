package dev.dakiya.tenant;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import java.time.Instant;

@Entity @Table(name = "tenants")
public class Tenant {
    @Id private UUID id;
    private String name;
    private Instant createdAt;
    @jakarta.persistence.Column(name = "is_demo", nullable = false)
    private boolean demo;
    @jakarta.persistence.Column(name = "expires_at")
    private Instant expiresAt;
    @jakarta.persistence.Column(name = "inbox_token", nullable = false)
    private String inboxToken;
    protected Tenant() { }
    public Tenant(UUID id, String name, Instant createdAt) { this(id, name, createdAt, false, null, java.util.UUID.randomUUID().toString().replace("-", "")); }
    public Tenant(UUID id, String name, Instant createdAt, boolean demo, Instant expiresAt, String inboxToken) {
        this.id = id; this.name = name; this.createdAt = createdAt; this.demo = demo; this.expiresAt = expiresAt; this.inboxToken = inboxToken;
    }
    public UUID getId() { return id; }
    public String getName() { return name; }
    public boolean isDemo() { return demo; }
    public Instant getExpiresAt() { return expiresAt; }
    public String getInboxToken() { return inboxToken; }
}
