package dev.dakiya.endpoint;

import dev.dakiya.tenant.Tenant;
import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity @Table(name="endpoints")
public class Endpoint {
    @Id private UUID id;
    @ManyToOne(fetch=FetchType.LAZY) @JoinColumn(name="tenant_id", nullable=false) private Tenant tenant;
    @Column(nullable=false) private String url;
    private String description;
    @Column(nullable=false) private boolean enabled;
    @Column(name="created_at") private Instant createdAt;
    @Column(name="updated_at") private Instant updatedAt;
    protected Endpoint() { }
    public Endpoint(UUID id, Tenant tenant, String url, String description) { this.id=id; this.tenant=tenant; this.url=url; this.description=description; this.enabled=true; this.createdAt=Instant.now(); this.updatedAt=this.createdAt; }
    public UUID getId(){return id;} public String getUrl(){return url;} public String getDescription(){return description;} public boolean isEnabled(){return enabled;}
    public void update(String url, String description, boolean enabled){this.url=url;this.description=description;this.enabled=enabled;this.updatedAt=Instant.now();}
}
