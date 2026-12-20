package dev.dakiya.tenant;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

@Entity @Table(name = "tenants")
public class Tenant {
    @Id private UUID id;
    private String name;
    private Instant createdAt;
    protected Tenant() { }
    public Tenant(UUID id, String name, Instant createdAt) { this.id = id; this.name = name; this.createdAt = createdAt; }
    public UUID getId() { return id; }
    public String getName() { return name; }
}
