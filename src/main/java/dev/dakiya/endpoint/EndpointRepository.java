package dev.dakiya.endpoint;
import java.util.*;
import org.springframework.data.jpa.repository.JpaRepository;
public interface EndpointRepository extends JpaRepository<Endpoint,UUID> { List<Endpoint> findAllByTenant_IdOrderByCreatedAtDesc(UUID tenantId); Optional<Endpoint> findByIdAndTenant_Id(UUID id, UUID tenantId); List<Endpoint> findAllByTenant_IdAndEnabledTrue(UUID tenantId); }
