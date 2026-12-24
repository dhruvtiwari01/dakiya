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
    @Column(name="rate_limit_capacity", nullable=false) private int rateLimitCapacity = 100;
    @Column(name="rate_limit_per_second", nullable=false) private double rateLimitPerSecond = 10;
    @Column(name="created_at") private Instant createdAt;
    @Column(name="updated_at") private Instant updatedAt;
    protected Endpoint() { }
    public Endpoint(UUID id, Tenant tenant, String url, String description) { this.id=id; this.tenant=tenant; this.url=url; this.description=description; this.enabled=true; this.createdAt=Instant.now(); this.updatedAt=this.createdAt; }
    public Endpoint(UUID id, Tenant tenant, String url, String description, int capacity, double perSecond) {
        this(id, tenant, url, description);
        this.rateLimitCapacity = capacity;
        this.rateLimitPerSecond = perSecond;
    }
    public UUID getId(){return id;} public String getUrl(){return url;} public String getDescription(){return description;} public boolean isEnabled(){return enabled;}
    public int getRateLimitCapacity(){return rateLimitCapacity;} public double getRateLimitPerSecond(){return rateLimitPerSecond;}
    public void update(String url, String description, boolean enabled, Integer capacity, Double perSecond){
        this.url=url;this.description=description;this.enabled=enabled;
        if(capacity!=null)this.rateLimitCapacity=capacity;
        if(perSecond!=null)this.rateLimitPerSecond=perSecond;
        this.updatedAt=Instant.now();
    }
}
