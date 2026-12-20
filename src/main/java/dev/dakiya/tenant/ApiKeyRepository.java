package dev.dakiya.tenant;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.Optional;
import java.util.UUID;
public interface ApiKeyRepository extends JpaRepository<ApiKey, UUID> { Optional<ApiKey> findByKeyHashAndRevokedAtIsNull(byte[] keyHash); }
