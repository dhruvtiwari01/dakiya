package dev.dakiya.tenant;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity @Table(name = "api_keys")
public class ApiKey {
    @Id private UUID id;
    @ManyToOne(fetch = FetchType.LAZY) @JoinColumn(name = "tenant_id", nullable = false) private Tenant tenant;
    @Column(name = "key_hash", nullable = false, unique = true) private byte[] keyHash;
    private String name;
    @Column(name = "created_at") private Instant createdAt;
    @Column(name = "revoked_at") private Instant revokedAt;
    protected ApiKey() { }
    public ApiKey(UUID id, Tenant tenant, byte[] keyHash, String name, Instant createdAt) { this.id=id; this.tenant=tenant; this.keyHash=keyHash; this.name=name; this.createdAt=createdAt; }
    public Tenant getTenant() { return tenant; }
    public Instant getRevokedAt() { return revokedAt; }
}
