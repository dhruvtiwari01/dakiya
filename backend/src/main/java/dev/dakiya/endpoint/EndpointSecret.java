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
    @Column(name="expires_at") private Instant expiresAt;
    @Column(name="retired_at") private Instant retiredAt;
    protected EndpointSecret() { }
    public EndpointSecret(UUID id, Endpoint endpoint, byte[] encryptedSecret){this.id=id;this.endpoint=endpoint;this.encryptedSecret=encryptedSecret;this.createdAt=Instant.now();}
    public UUID getId(){return id;} public Endpoint getEndpoint(){return endpoint;} public byte[] getEncryptedSecret(){return encryptedSecret;} public Instant getCreatedAt(){return createdAt;} public Instant getExpiresAt(){return expiresAt;} public Instant getRetiredAt(){return retiredAt;}
    public void expiresAt(Instant value){this.expiresAt=value;}
    public void retire(Instant now){this.retiredAt=now;}
}
