# Stage notes

## Stage 1 — foundation, endpoints, and events

### Built

- Spring Boot application, PostgreSQL/Redis Compose services, Flyway schema, and OpenAPI UI.
- Tenant bootstrap and bearer API-key authentication; endpoint management with AES-GCM encrypted signing secrets.
- HTTPS endpoint validation, idempotent event ingestion, and one pending delivery per enabled endpoint.
- Tests written, NOT executed (Maven and Docker are unavailable in the authoring environment).

### Five important decisions and trade-offs

1. Tenant API keys use 256 random bits and SHA-256 storage. This keeps lookup simple while making guessing infeasible.
2. Endpoint secrets use AES-256-GCM and a deployment key. Losing that key makes stored secrets unreadable; key rotation is deferred.
3. Idempotency is scoped to a tenant. A repeated key returns the original event and ignores later content, keeping delivery creation exactly once.
4. Delivery rows are materialized during event acceptance for enabled endpoints. This makes the accepted fan-out explicit but means a very large endpoint list can lengthen the request transaction.
5. URL validation checks DNS answers at registration. Stage 2 must repeat checks immediately before delivery and account for DNS rebinding.

### Interview questions

1. **Why store only a hash of an API key?** A database leak then does not directly reveal usable credentials; the random key has enough entropy to resist brute force.
2. **Why use AES-GCM for endpoint secrets?** It encrypts and authenticates the data, so tampering is detected as well as plaintext being hidden.
3. **How does event idempotency work during concurrent requests?** PostgreSQL’s unique `(tenant_id, idempotency_key)` constraint picks one insert; all callers then read and return the same event id, while only the winning insert creates deliveries.

### CI follow-up

- Initial master run `50647745730` and Stage 1 tag run `50647768991` both failed before the integration tests could start. Testcontainers 1.20.6 used Docker API 1.32, which the GitHub runner daemon rejected because it requires at least API 1.40.
- Upgraded the Testcontainers BOM to 1.21.4 in `backend/pom.xml`. The follow-up master run `50648041662` completed successfully, including the Testcontainers integration tests.
- No tests were removed, skipped, or weakened.
