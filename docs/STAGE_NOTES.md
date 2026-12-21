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

## Stage 2 — worker and retries

### Built

- Added Flyway `V2__delivery_leases.sql` with lease expiry and a random lease token on each in-progress delivery.
- Added short `SKIP LOCKED` claim transactions that increment attempts and create attempt rows before committing. HTTP requests run after the claim transaction has ended, on Java virtual threads.
- Added non-redirecting HTTP delivery with connect/read timeouts, capped generic attempt messages, and no stored response body.
- Added DNS validation in OkHttp's resolver so the validated address list is the one used by the socket connection. Private and link-local ranges stay blocked; loopback requires the explicit local setting.
- Added exponential retry delays with positive jitter, configurable maximum attempts, `DEAD` state, lease recovery after crashes, worker/API profiles, and HTTP 409 for changed payloads under a reused idempotency key.
- Tests written and executed by GitHub Actions; run `50844330929` passed with 16 tests, 0 failures, 0 errors, and 0 skips. They were not executed locally.

### Five key design decisions

1. The queue claim is a separate transactional service call. Its transaction commits before any HTTP work, so slow receivers do not hold database locks or connections.
2. Each claim has a lease token. Recovery marks the unfinished attempt as `WORKER_CRASH`, and a late response cannot update a delivery after another worker has reclaimed it.
3. Attempts are inserted at claim time and finished after the HTTP result. Crashed workers therefore still leave an attempt record.
4. OkHttp's custom DNS lookup validates every returned address and gives that same list to its connection logic, preventing a public-to-private DNS rebind between validation and connect.
5. Response bodies are not persisted. Attempt diagnostics store status, latency, error type, and a bounded message, avoiding payload or secret exposure and unbounded body storage.

### CI failures

- No Stage 2 CI failures. The main branch run `50844330929` completed successfully.

### Interview questions

1. **Why does the worker commit its claim before sending HTTP?** The database transaction stays short, and no row lock or connection is held during receiver latency.
2. **How does the lease token help after a crash?** A replacement worker receives a new token; if the old worker later returns, its update no longer matches and cannot overwrite the new attempt.
3. **How does the worker avoid DNS rebinding?** The HTTP client's resolver validates all resolved addresses and returns those exact addresses for the socket connection.
