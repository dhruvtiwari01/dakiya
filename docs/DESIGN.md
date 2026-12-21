# Dakiya design decisions

## Stage 1 — foundation, endpoints, and events

- PostgreSQL is the source of truth; Flyway owns schema changes and Hibernate only validates the schema.
- API keys are 256 random bits and only their SHA-256 hashes are stored. The plaintext is returned once at tenant creation.
- Endpoint secrets use AES-256-GCM with a fresh 96-bit nonce per ciphertext. The 32-byte key is base64 configured through `DAKIYA_ENCRYPTION_KEY`.
- Tenant context is established by the API-key filter and every endpoint/event query includes the tenant id.
- Event idempotency is unique per tenant. Repeated submissions return the original event id and do not create duplicate deliveries; the first accepted payload wins.
- A delivery row is created for each endpoint enabled at event acceptance time.
- Endpoint URL validation blocks local and special-use address ranges at registration. Stage 2 also validates the address list used by the HTTP connection to prevent DNS rebinding.
- Tenant creation is an open bootstrap endpoint in this stage. A production deployment must place tenant provisioning behind an operator-controlled boundary before exposing it publicly.
- The Maven project and Java sources live in `backend/`; Compose infrastructure and repository-level documentation stay at the root.

## Stage 2 — worker and retries

- Delivery claims run in a short transaction using `FOR UPDATE SKIP LOCKED`; each claim increments the attempt count, creates its attempt row, and assigns a lease token before commit. HTTP runs after that transaction returns.
- The worker profile polls the PostgreSQL queue and fans claims out on virtual threads. The default profile remains API-only; `api,worker` enables both.
- Expired leases close the abandoned attempt as `WORKER_CRASH`. A new lease token prevents a late old worker from overwriting the recovered delivery state.
- Retry timing uses capped exponential delay plus positive jitter. Attempts beyond the configured maximum end in `DEAD`.
- OkHttp's DNS hook validates the exact resolved address list used for each connection, closing the DNS check/connect rebinding gap. Loopback is allowed only when the explicit local-endpoints setting is enabled; private and link-local ranges remain blocked.
- Receiver response bodies are never stored. Attempt rows keep status, latency, error type, and a bounded generic error message, so there is no unbounded response-body field to truncate.
- Reusing an idempotency key with different JSON content returns HTTP 409; PostgreSQL JSONB equality treats formatting-only changes as the same payload.
- HTTP status failures and transport failures use the same retry schedule in this stage. Classification beyond the stored error type is deferred.
