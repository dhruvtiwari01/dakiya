package dev.dakiya.endpoint;
import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;
@Entity @Table(name="endpoint_secrets")
public class EndpointSecret {
    @Id private UUID id;
    @ManyToOne(fetch=FetchType.LAZY) @JoinColumn(name="endpoint_id", nullable=false) private Endpoint endpoint;
    @Column(name="encrypted_secret", nullable=false) private byte[] encryptedSecret;
    @Column(name="created_at") private Instant createdAt;
    protected EndpointSecret() { }
    public EndpointSecret(UUID id, Endpoint endpoint, byte[] encryptedSecret){this.id=id;this.endpoint=endpoint;this.encryptedSecret=encryptedSecret;this.createdAt=Instant.now();}
}
