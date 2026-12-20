package dev.dakiya.endpoint;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
public interface EndpointSecretRepository extends JpaRepository<EndpointSecret,UUID> { }
