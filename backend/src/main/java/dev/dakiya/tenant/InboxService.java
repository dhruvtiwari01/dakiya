package dev.dakiya.tenant;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.dakiya.endpoint.EndpointSecret;
import dev.dakiya.endpoint.EndpointSecretRepository;
import dev.dakiya.endpoint.SecretCipher;
import dev.dakiya.signing.HmacSigner;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class InboxService {
    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final TenantRepository tenants;
    private final EndpointSecretRepository secrets;
    private final SecretCipher cipher;
    private final HmacSigner signer;
    private final String baseUrl;
    private final int maxBodyBytes;

    public InboxService(JdbcTemplate jdbc, ObjectMapper mapper, TenantRepository tenants, EndpointSecretRepository secrets,
            SecretCipher cipher, HmacSigner signer,
            @Value("${dakiya.inbox.base-url:http://localhost:8080}") String baseUrl,
            @Value("${dakiya.inbox.max-body-bytes:65536}") int maxBodyBytes) {
        this.jdbc = jdbc; this.mapper = mapper; this.tenants = tenants; this.secrets = secrets;
        this.cipher = cipher; this.signer = signer; this.baseUrl = baseUrl.replaceAll("/+$", ""); this.maxBodyBytes = maxBodyBytes;
    }

    @Transactional
    public void receive(String token, Map<String, String> headers, byte[] rawBody) {
        if (rawBody.length > maxBodyBytes) throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "Inbox request is too large");
        UUID tenantId = jdbc.query("SELECT id FROM tenants WHERE inbox_token = ? AND (expires_at IS NULL OR expires_at > now())",
                (rs, row) -> rs.getObject("id", UUID.class), token).stream().findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        String jsonHeaders;
        try { jsonHeaders = mapper.writeValueAsString(headers); }
        catch (Exception impossible) { throw new IllegalStateException("Could not store inbox headers", impossible); }
        jdbc.update("INSERT INTO inbox_requests (id, tenant_id, headers, body) VALUES (?, ?, CAST(? AS jsonb), ?)",
                UUID.randomUUID(), tenantId, jsonHeaders, new String(rawBody, StandardCharsets.UTF_8));
        jdbc.update("""
                DELETE FROM inbox_requests WHERE tenant_id = ? AND id NOT IN
                  (SELECT id FROM inbox_requests WHERE tenant_id = ? ORDER BY received_at DESC, id DESC LIMIT 50)
                """, tenantId, tenantId);
    }

    @Transactional(readOnly = true)
    public InboxUrl url(UUID tenantId) {
        Tenant tenant = tenants.findById(tenantId).filter(t -> t.getExpiresAt() == null || t.getExpiresAt().isAfter(Instant.now()))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        return new InboxUrl(baseUrl + "/inbox/" + tenant.getInboxToken());
    }

    @Transactional(readOnly = true)
    public List<InboxRequest> list(UUID tenantId, int limit, int offset) {
        if (limit < 1 || limit > 50 || offset < 0) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid page bounds");
        return jdbc.query("""
                SELECT id, headers::text AS headers, body, received_at FROM inbox_requests
                WHERE tenant_id = ? ORDER BY received_at DESC, id DESC LIMIT ? OFFSET ?
                """, (rs, row) -> new InboxRequest(rs.getObject("id", UUID.class),
                readHeaders(rs.getString("headers")), rs.getString("body"), rs.getTimestamp("received_at").toInstant()),
                tenantId, limit, offset);
    }

    @Transactional(readOnly = true)
    public Verification verify(UUID tenantId, UUID requestId, UUID endpointId) {
        InboxRequest request = jdbc.query("""
                SELECT i.headers::text AS headers, i.body FROM inbox_requests i
                JOIN endpoints ep ON ep.tenant_id = i.tenant_id
                WHERE i.id = ? AND i.tenant_id = ? AND ep.id = ?
                """, (rs, row) -> new InboxRequest(requestId,
                readHeaders(rs.getString("headers")), rs.getString("body"), null),
                requestId, tenantId, endpointId).stream().findFirst().orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        String timestamp = header(request.headers(), "Dakiya-Timestamp");
        String signature = header(request.headers(), "Dakiya-Signature");
        byte[] rawBody = request.body().getBytes(StandardCharsets.UTF_8);
        boolean valid = false;
        for (EndpointSecret endpointSecret : secrets.findAllByEndpoint_IdOrderByCreatedAtDesc(endpointId)) {
            if (endpointSecret.getRetiredAt() != null || endpointSecret.getExpiresAt() != null && !endpointSecret.getExpiresAt().isAfter(Instant.now())) continue;
            byte[] plain = cipher.decryptBytes(endpointSecret.getEncryptedSecret());
            try {
                valid |= signer.verify(plain, timestamp, rawBody, signature, Instant.now());
            } finally {
                java.util.Arrays.fill(plain, (byte) 0);
            }
        }
        return new Verification(valid, valid ? "Signature valid" : "No active endpoint secret matched the signature");
    }

    private String header(Map<String, String> headers, String expected) {
        if (headers == null) return null;
        return headers.entrySet().stream().filter(entry -> entry.getKey().equalsIgnoreCase(expected)).map(Map.Entry::getValue).findFirst().orElse(null);
    }

    private Map<String, String> readHeaders(String json) {
        try { return mapper.readValue(json, new TypeReference<Map<String, String>>() { }); }
        catch (Exception invalidStoredJson) { throw new IllegalStateException("Stored inbox headers could not be read", invalidStoredJson); }
    }

    public record InboxUrl(String url) { }
    public record InboxRequest(UUID id, Map<String, String> headers, String body, Instant receivedAt) { }
    public record Verification(boolean valid, String message) { }
}
