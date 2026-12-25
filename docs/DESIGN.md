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

## Stage 3 — signing, logs, and replay

- HMAC-SHA256 signs the exact raw JSON body bytes with `timestamp + "." + body`. The timestamp is sent in Unix seconds and included in the signed bytes; the signature uses a `v1=` prefix so future versions can share a comma-separated header.
- Endpoint signing secrets remain encrypted at rest and are decrypted only while preparing a send. The temporary byte array is cleared after computing the signature. Verification uses `MessageDigest.isEqual` and enforces a configurable timestamp tolerance.
- Delivery and attempt APIs always derive tenant ownership through the event and endpoint relationships. Missing and cross-tenant IDs share a 404 response to avoid revealing resource existence.
- Replay inserts a new pending delivery linked to its source with `replayed_from`; existing attempts and delivery state are never rewritten. A row lock on the source serializes duplicate requests, and a configurable cooldown returns the already queued replay.
- Bulk replay filters source deliveries in the tenant, orders them deterministically, and caps the requested batch size. It intentionally excludes replay rows from future bulk selection to avoid unbounded replay chains.
- Attempt query results include status code, latency, and error type, but not payloads, response bodies, or secret material. Pagination is capped at 100 rows per page.

## Stage 4 — circuit breakers, rate limits, and ordering

- PostgreSQL stores one circuit row per endpoint, including consecutive failures and open/probe deadlines. A row lock makes the HALF_OPEN transition a single shared probe across worker processes; an expired probe lease lets another worker recover after a crash.
- A successful probe resets the breaker. A probe failure reopens it. Results from requests admitted while CLOSED cannot close a breaker after another request has already opened it.
- Redis runs the token bucket Lua script atomically and uses Redis server time so worker clock skew does not affect refill. Capacity and refill rate are endpoint fields set through endpoint create/update APIs; environment variables provide defaults.
- Workers remove the provisional attempt and decrement the claimed attempt count when a breaker or token bucket defers delivery. The next check time is stored in `next_attempt_at`, and pending rows are selected only when due.
- The claim query excludes a delivery while an earlier non-terminal delivery for the same endpoint and non-null ordering key exists. Different keys remain eligible in parallel.
- A DEAD delivery is terminal for ordering, so later events can proceed. This avoids blocking a key forever but means the receiver may never observe the DEAD event; replaying it later can deliver it after newer events.

## Stage 5A — fairness and adaptive concurrency

- V5 adds tenant scheduler weight and in-flight cap fields. Claims rank due rows within each tenant and interleave weighted ranks while retaining the Stage 4 ordering predicate. Tenant rows are locked with `SKIP LOCKED` for the short claim transaction so concurrent claims observe committed in-flight counts.
- Redis sorted-set leases bound endpoint concurrency across workers; expired scores are removed during acquisition, so a crashed worker cannot retain a slot indefinitely. HTTP work remains outside the PostgreSQL transaction.
- Endpoint concurrency is persisted in PostgreSQL. AIMD increments after a configured consecutive-success window and halves on 429, 5xx, or timeout, with a floor of one and configured ceiling.
- `Retry-After` seconds and RFC 1123 dates set the next due time. A new retry counter excludes these server-directed waits from the retry budget while the actual HTTP attempt remains logged.
- Verification limitation: local Testcontainers integration tests require Docker, which is unavailable in the current environment. CI is the required integration verification path.
