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
- Tenant claims first bound each tenant's candidate rows by its available in-flight slots, then interleave those small candidate lists. A partial index on processing deliveries supports the shared in-flight count.
- Verification limitation: local Testcontainers integration tests require Docker, which is unavailable in the current environment. CI is the required integration verification path.

## Stage 5B — signing-secret rotation and poison-event quarantine

- V6 adds expiry/retirement metadata to endpoint secrets and quarantine metadata to events. Delivery states `PAUSED` and `CANCELLED` keep quarantined work out of the claim query without deleting attempt history.
- A rotation sets an expiry on the current secret and inserts a fresh encrypted secret. Existing expiry deadlines are not extended by later rotations. Delivery claims load only unretired, unexpired secrets; the sender decrypts them briefly and emits each HMAC as one `v1=` member.
- Secret expiry is enforced at claim time and a worker-profile scheduled task marks expired rows retired. This means API-only deployments still stop signing with expired rows even when no worker scheduler is active.
- Quarantine triggers on any DEAD delivery or once 400/422 attempts span the configured number of distinct endpoints. It pauses only pending and retry-wait work. Release clears quarantine and resets paused delivery attempt counters; discard cancels all non-successful deliveries.
- The early-retire API accepts only an overlapping old secret, preventing accidental retirement of the current secret. Secret metadata never includes ciphertext or plaintext.
- Known limitation: a request already in flight when quarantine occurs can finish; the delivery lease token prevents it from changing a delivery after an operator changes its state.

## Stage 5C — dry-run replay and failure classification

- Dry runs are synchronous, tenant-scoped API requests capped at 50 events. They select event ids or a type/time filter, validate the test URL before recording the run, and use the same DNS validation again in the HTTP client's resolver immediately before connect.
- A dry-run secret is generated once per request, returned once, and never persisted. Dry-run sends use a separate sender method and do not claim deliveries or invoke the breaker, endpoint token bucket, adaptive concurrency, or real attempt logger.
- PostgreSQL stores run metadata and per-event status, latency, and failure category. Redis applies a fixed-window per-tenant request limit. The test URL is not stored.
- Failure categories are stored on normal worker attempts and mapped to fixed text at read time. Historical attempts receive a category backfill in V7. Existing detailed `error_type` remains available.
- Known limitation: dry runs run synchronously, so caller latency includes receiver response time for each selected event.

## Stage 5D — Java receiver SDK

- The SDK is an independent Java 21 Maven project with only JUnit as a test dependency. Signature verification uses the timestamp and exact raw body bytes, compares all supplied signatures in constant time, and returns a reason instead of throwing for malformed request values.
- The in-memory idempotency implementation stores expiry by Dakiya event id and atomically admits only the first duplicate inside the window. Its entries are process-local and are lost on restart; applications needing durable or cross-instance deduplication should implement the interface with shared storage.
- Backend and SDK tests read the same vector file so the signature format is checked on both sides.

## Stage 8A — demo workspace, inbox, summary, and production safeguards

- Demo creation combines a Redis fixed-window count keyed by a one-way IP digest with a PostgreSQL transaction advisory lock around the live-tenant count. This keeps abuse limits and the global cap shared across app instances without persisting client IP addresses.
- Demo quota checks lock the tenant row in the same transaction as endpoint or event creation. Idempotency lookup happens before event quota accounting so a valid duplicate is still idempotent.
- Demo expiry is checked during API-key authentication and request handling, then asynchronous API-profile cleanup removes related tenant data in bounded batches.
- The inbox has an unguessable per-tenant token. Only its exact configured origin and `/inbox/{token}` path receives the built-in private-address exception; the sender performs address validation again immediately before connect. Inbox body size and rolling request count are bounded.
- Summary values are derived with tenant-filtered PostgreSQL queries. Daily chart buckets are read from delivery rows; the UI does not invent activity values.
- The summary reports a completed-delivery count so the browser can distinguish a true measured zero from a missing success-rate or latency sample.
- CORS is opt-in by origin list. The `prod` profile requires HTTPS endpoint URLs, forbids wildcard CORS, disables local endpoints, and binds actuator management to loopback. The API-key filter lets CORS preflight requests reach Spring's CORS handler.

## Stage 8B — browser console

- The UI is a root-level Vite app, separate from the Maven backend. `VITE_API_BASE_URL` chooses the API origin; the backend's explicit CORS origins must include the browser origin for cross-origin use.
- API keys stay in browser `sessionStorage`, are added only to API requests, and are removed on sign-out. The login view checks a supplied key against the summary endpoint before opening the app.
- Pages use the existing event, endpoint, delivery, replay, quarantine, dry-run, failure-insight, and inbox APIs. Charts use the new persisted summary buckets. No fake delivery-series data is shipped.
- Added tenant-scoped `GET /api/deliveries` with status and page filters because the existing APIs only listed deliveries by event, endpoint, or dead-letter state. Delivery summaries now include event type and endpoint URL for readable table rows.
- Radix Dialog provides keyboard-aware dialogs for endpoint creation and one-time secret display. Layouts collapse to a mobile navigation drawer and respect reduced-motion preferences.
- Vitest and Testing Library cover public landing and login routing. GitHub Actions installs with `npm ci`, runs tests, and makes a production build.

## Stage 8C: frontend access and sample mode

- The frontend stores a Light/Dark/System preference in local storage. New browser profiles choose Light regardless of the operating system setting; System is the only option that follows the OS preference. CSS uses a shared token set and readable minimum sizes for controls and captions.
- Sample mode is an isolated client-side adapter loaded with a dynamic import only when selected. Its data lives in module memory, the marker/key are session-only, and each sample session gets a fresh seed. All frontend API calls branch into the adapter before `fetch`, so sample mode cannot mix tenant API data or deliver requests.
- Local Vite requests use a development proxy to `http://localhost:8080`. `VITE_API_BASE_URL` opts into a direct API origin, while `VITE_API_PROXY_TARGET` changes the proxy destination. The API's development CORS default allows `http://localhost:5173`; the `prod` profile only uses the explicitly configured allowlist.
- Protected routes redirect to login with the full path, query, and hash in router state. Successful authentication returns to that location. API errors are normalized before display; network failures include the configured server URL and point to sample mode.

Trade-offs: sample mode provides predictable, editable UI flows without persistence, cryptographic validation, real receiver calls, or server-side quotas. Refreshing starts from its seed. Browser samples are clearly labeled and must not be treated as delivery evidence.
