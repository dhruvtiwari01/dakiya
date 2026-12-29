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

## Stage 3 — signing, logs, and replay

### Built

- Added HMAC-SHA256 signing over Unix timestamp plus exact request-body bytes, versioned signature headers, constant-time verification, and timestamp tolerance checks.
- Added tenant-scoped paginated event/endpoint delivery queries, delivery detail with attempt summaries, and dead-letter listing.
- Added single and filtered bulk replay as new linked delivery rows, a configurable batch ceiling, and a cooldown that prevents duplicate replay rows.
- Added Flyway `V3__delivery_replay_links.sql` to add the replay parent reference and index, while removing the old event/endpoint uniqueness constraint so replay creates a distinct delivery.
- Tests were executed by GitHub Actions run `51269770871`: 23 tests, 0 failures, 0 errors, 0 skipped. Tests were not executed locally.

### Five key design decisions

1. Sign the body bytes that the HTTP client sends, avoiding signature differences from JSON re-serialization.
2. Decrypt signing material at send time and clear the temporary byte array after HMAC calculation.
3. Use a new delivery row for replay and retain a parent link, preserving the original outcome and attempt history.
4. Lock the source delivery during replay and check for a recent child so concurrent duplicate requests converge on one replay.
5. Scope all reads and replay selection through tenant ownership joins; return 404 for resources owned by another tenant.

### CI failures

- Run `51269216457`: the new test imported `DeliveryWorker` from `dev.dakiya.delivery`, while the class is in `dev.dakiya.worker`. Fixed the test import in commit `202084e`.
- Run `51269478510`: the bulk replay fixture created each delivery on a different endpoint, so the endpoint filter correctly matched only one. Reworked the fixture to create the events on the same endpoint in commit `d1b7a79`.
- Follow-up run `51269770871` passed all 23 tests.

### Interview questions

1. **Why include a timestamp in the HMAC input?** It lets a receiver reject old signed requests while ensuring an attacker cannot change the timestamp without invalidating the signature.
2. **Why preserve a replay as a new delivery?** It keeps original attempt logs and final status intact while making the new send independently observable.
3. **How are duplicate replay requests handled?** A source-row lock serializes them, then the cooldown check reuses the recently created child instead of inserting another row.

## Stage 4 — circuit breakers, rate limits, and ordering

### Built

- Added Flyway `V4__endpoint_protection.sql` with per-endpoint rate settings, durable circuit state, and indexes for ordered delivery claims.
- Added a PostgreSQL-backed CLOSED/OPEN/HALF_OPEN breaker with a single leased probe and tenant-scoped endpoint health API.
- Added an atomic Redis Lua token bucket with endpoint-level capacity/refill settings and environment-configured defaults.
- Added no-attempt rescheduling for breaker/rate-limit deferrals and claim-query ordering by endpoint and event ordering key.
- GitHub Actions run `51622562872` executed 27 tests: 0 failures, 0 errors, 0 skipped. Tests were not executed locally.

### Five key design decisions

1. Keep breaker state in PostgreSQL so every worker sees the same state and it survives process restarts.
2. Lease the HALF_OPEN probe in the same locked breaker row so only one worker probes at a time; an expired probe can be reclaimed after a crash.
3. Use Redis Lua and Redis server time for atomic token refill across workers without relying on application clock agreement.
4. Store endpoint rate settings in PostgreSQL and allow API overrides while retaining environment-configured defaults.
5. Treat DEAD as terminal for ordering so a permanently failing key does not block all later events; operators can replay the skipped event separately.

### CI failures

- Run `51621798975`: test compilation failed because the test helper `status(UUID)` shadowed MockMvc's static `status()` matcher. Renamed the helper to `deliveryStatus` in commit `892374c`.
- Run `51621984727`: the initial runner hit HTTP 429 downloading the Maven Wrapper distribution; rerunning the job reached tests. The ordering test then compared delivery IDs with the receiver's `Dakiya-Event-Id` header. Corrected it to look up and compare event IDs in commit `ef5e326`.
- Follow-up run `51622562872` passed all 27 tests.

### Interview questions

1. **How do multiple workers share one half-open probe?** They lock the endpoint's breaker row; the first acquires the probe lease and other workers defer until the state changes or the lease expires.
2. **Why use Lua for the token bucket?** Redis executes the refill and consume steps atomically, so concurrent workers cannot spend the same token.
3. **What happens when an ordered delivery becomes DEAD?** It no longer blocks later events for that key. This preserves progress, with the trade-off that replay can arrive after newer events.

## Stage 5A — fairness and adaptive concurrency

- Added V5 tenant weights/in-flight caps and endpoint concurrency fields. Claims interleave tenant-ranked rows and take tenant row locks while selecting capped batches.
- Added Redis sorted-set endpoint leases, DB-persisted AIMD limit updates, Retry-After seconds/date parsing, and health output for the current endpoint limit.
- Added local receiver tests for Retry-After formats and Testcontainers coverage for adaptive updates, lease expiry, and a 10,000/10 tenant backlog with concurrent claimers.
- GitHub Actions run `51825091282` executed 31 tests: 0 failures, 0 errors, 0 skipped. Local `mvnw verify` could not start Testcontainers because Docker was unavailable.
- Retry-After waits use a separate retry budget counter: the HTTP attempt is logged, but a server-directed delay does not consume a retry.

### Five key design decisions

1. Interleave tenant-local row ranks using the stored scheduler weight so backlog size does not determine which tenant gets the next claim.
2. Lock tenant rows only during the short claim transaction so simultaneous workers account for committed in-flight work before selecting more rows.
3. Store endpoint concurrency limits and success streaks in PostgreSQL while using Redis sorted-set leases for cross-worker slots.
4. Expire Redis leases by score during acquisition so a crashed worker's slot becomes available without a cleanup process.
5. Keep total attempt numbers for unique attempt logs and use a separate retry counter so Retry-After waits do not spend retry budget.

### CI failures

- Run `51824814827`: lease-recovery SQL selected only `retry_count` after the V5 edit, but the attempt update still referenced `attempt_count`. Selected both counters in the recovery CTE in commit `3384762`.
- Follow-up run `51825091282` passed all 31 tests.

### Interview questions

1. **How does the claim cap avoid races?** Workers briefly lock tenant rows during the transactional claim, so another claim skips those tenants until the in-flight count is committed.
2. **Why use Redis sorted sets for endpoint slots?** Each delivery has a lease expiry score, allowing the next worker to prune crashed workers and enforce the shared limit atomically.
3. **How does Retry-After interact with retries?** The request remains in the attempt log, while its separate retry counter is unchanged and its next due time follows the receiver's delay.

## Stage 5B — secret rotation and poison-event quarantine

### Built

- Added V6 secret expiry/retirement and event quarantine columns, plus `PAUSED` and `CANCELLED` delivery states.
- Added tenant-scoped secret rotation, metadata, and early-retirement APIs. Delivery headers now include all unexpired and unretired secret signatures during overlap.
- Added scheduled secret expiry cleanup and claim-time filtering so expired secrets are not used even if the API profile runs without a worker.
- Added quarantine detection on DEAD and on payload 400/422 responses across the configured number of distinct endpoints. Added tenant-scoped list, release, and discard APIs.
- Added local receiver integration coverage for overlap verification, early retirement, metadata secrecy, poison threshold, pause, release, discard, and cross-tenant access. Tests are written, NOT executed locally.

### Five key design decisions

1. Keep prior expiry deadlines stable during repeated rotations so a later rotation does not extend an older key's validity.
2. Filter active signing secrets in the delivery claim and check validity at send preparation, while keeping secret values encrypted at rest.
3. Keep secret metadata separate from ciphertext so list responses cannot expose credentials.
4. Pause only pending and retry-wait deliveries on quarantine; already completed attempt records remain intact.
5. Release resets paused delivery counters, while discard cancels non-successful deliveries and preserves successful history.

### CI failures

- Run `51905892557`: worker claims failed decoding PostgreSQL's newline-wrapped base64 ciphertext with Java's basic decoder, which also caused the ordering test to fail before delivery. Switched to the MIME decoder in commit `14438bb`.
- Run `51906117111`: the 10,000-row fairness test timed out because the claim query recalculated each tenant's in-flight count for every pending row. Moved the aggregate into one materialized CTE in `13abf24`; the unbounded rank still timed out.
- Run `51906428951`: the 10,000-row fairness test still timed out, and the concurrent rate-limit test observed four receiver calls where its one-token setup expected one. Bounded each tenant's candidates to its available slots before fair interleaving, with a partial processing index, in `38e65fe`. Both cases passed in the following run `51906923715`; that run exposed the separate poison-threshold race fixed in `a42dd8a`.
- Run `51906923715`: two simultaneous 400 responses for one event each saw an incomplete distinct-endpoint count, so quarantine did not trigger. Locked the event row while recording each result in `a42dd8a`.
- Run `51907501175`: the fairness test used equal weights and a single large batch, and the 10,000-row tenant filled the observed claims before the assertion saw the smaller tenant. Updated the fixture to configure the small tenant's weight and use four concurrent bounded claims; it still checks the 10,000-row backlog and the other tenant's cap.
- Run `51907142827`: passed. The combined CI job ran 41 backend and 5 SDK tests with no failures, errors, or skips.
- Follow-up run `51955531855`: passed with the weighted fairness fixture; 41 backend tests and 5 SDK tests, no failures, errors, or skips.
- Local compile review first found a missing `AtomicReference` import and a duplicate switch case; both were fixed before the final backend compile check. The 14 selected backend unit tests and all 5 SDK tests ran locally with no failures; backend Testcontainers tests were not executed locally.

### Interview questions

1. **How can a receiver accept both old and new keys during rotation?** Dakiya signs the same timestamp and body with every active key and places the versioned signatures in one comma-separated header.
2. **Why is the overlap deadline not extended by another rotation?** Keeping the first deadline bounds how long an older key remains accepted even if rotations happen repeatedly.
3. **Why pause deliveries instead of deleting them during quarantine?** Paused rows retain event history and can be safely released or discarded by a tenant operator.

## Stage 5C — dry-run replay and failure classification

### Built

- Added V7 dry-run tables and attempt failure categories, including a backfill for earlier attempts.
- Added the tenant-scoped dry-run API with event-id or event-type/time selection, a 50-event maximum, validated test destinations, one-time HMAC secrets, stored reports, and a per-tenant Redis request limit.
- Added static failure-category suggestions and a tenant-scoped endpoint/time-window breakdown API.
- Added Testcontainers tests for no mutation to real delivery state, private URL rejection, rate limits, category storage, tenant scope, and empty breakdowns. Tests are written, NOT executed locally.

### Five key design decisions

1. Keep dry-run HTTP requests outside the delivery worker so they cannot consume real queue capacity or mutate breaker and endpoint rate state.
2. Validate the URL on request and again in the sender's active DNS resolver to cover changes between selection and connect.
3. Return a new signing secret once and never store it; only run metadata and event-level outcomes are persisted.
4. Apply dry-run limits per tenant in Redis so workers and API instances share the same fixed-window count.
5. Store failure categories on attempts but derive suggested fixes from static code at read time so wording stays uniform and no suggestion text needs migration.

### CI failures

- See the Stage 5B CI failure list above; the combined CI run covers Stage 5C.

### Interview questions

1. **Why does a dry run avoid the delivery queue?** It must report what a request would do without incrementing attempts, affecting ordering, or changing protection state for real traffic.
2. **How is a dry-run URL protected from DNS rebinding?** The normal URL policy checks it before the run, and the HTTP client's resolver checks the actual address list again before connecting.
3. **Why store a category separately from a suggested fix?** A stable category supports counts and filtering, while the short fix text can change without rewriting attempt history.

## Stage 5D — receiver SDK

### Built

- Added the independent plain Java 21 receiver SDK Maven project and wrapper scripts. It now lives at `sdk/receiver-java/`.
- Added a result-based signature verifier for multiple rotation signatures, timestamp tolerance, and constant-time digest comparison.
- Added an expiring in-memory idempotency interface and implementation keyed by event id.
- Added `docs/api/signature-test-vectors.json` and made both backend and SDK tests read the same known vector. Added the SDK test project to the GitHub Actions workflow.
- The 5 SDK tests ran locally with no failures. Backend Testcontainers tests are written, NOT executed locally.

### Five key design decisions

1. Keep the SDK free of Spring and runtime dependencies so it can fit a plain Java receiver.
2. Return a typed failure reason for bad input instead of throwing from request verification.
3. Check every secret against every well-formed signature during rotation and use constant-time byte comparison.
4. Inject a `Clock` into the idempotency implementation to make expiry tests deterministic.
5. Document that the in-memory implementation is process-local and that production receivers can supply a durable implementation through the same interface.

### CI failures

- See the Stage 5B CI failure list above; the combined CI run covers the SDK workflow step.

### Interview questions

1. **Why verify the raw body bytes?** JSON parsing and serialization can change whitespace or property order, which would produce a different HMAC input.
2. **Why compare every rotation key?** During overlap either the current or previous key can authenticate a delivery, without revealing which key matched through an early exit.
3. **What limitation does the in-memory idempotency store have?** A process restart or a second receiver instance has separate state, so durable deployments should implement the interface with shared storage.

## Stage 8A — demo workspace and request inbox

### Built

- Added expiring demo tenants with Redis per-IP creation limits, a database-serialized live tenant cap, and configurable endpoint, daily event, and payload quotas.
- Added a per-tenant inbox with a bounded request history, body-size limits, credential-header redaction, and HMAC verification against active endpoint secrets.
- Added a tenant-scoped summary API with queue counts, latency percentiles, recent failures, and seven persisted daily delivery buckets.
- Included a completed-delivery count so an empty workspace does not display an unmeasured zero success rate or latency.
- Added explicit CORS allowlisting and a production profile that requires HTTPS, disables local endpoints, prevents wildcard CORS, and restricts management binding to loopback.
- Added six Testcontainers integration test methods using a local HTTP receiver. Test sources compiled. Tests written, NOT executed: Docker is unavailable locally.
- The full Maven run discovered 21 tests: 16 unit tests completed successfully, while the five Spring/Testcontainers integration test classes errored before executing because Testcontainers could not find Docker.

### Five key design decisions

1. Use Redis for per-IP rate limits and a PostgreSQL advisory lock for the shared maximum number of live demos.
2. Lock a tenant row when applying endpoint and event quotas so concurrent requests cannot pass the same count.
3. Check idempotency before counting a new demo event, preserving the existing duplicate-event behavior.
4. Permit loopback only for the exact configured inbox origin and token path, then revalidate DNS when connecting.
5. Build summary chart buckets from real delivery rows and show an empty state when no delivery data exists.

### CI failures

- Local `mvnw verify` failed before integration methods ran because Docker is not installed (`Could not find a valid Docker environment`). This is an environment limitation, not a test assertion failure. Full Testcontainers execution is pending GitHub Actions.

### Interview questions

1. **Why use a database lock for the live demo cap?** The cap must remain correct across more than one API process, so a process-local counter would not be sufficient.
2. **Why check idempotency before a demo quota?** A retry of an event already accepted should return its existing result without charging the daily event limit again.
3. **Why is the inbox's SSRF exception path-specific?** Allowing all requests to a private host would create an internal network access path; limiting it to the configured receiver token makes the exception narrow.

## Stage 8B — web console

### Built

- Added the responsive root-level React/Vite/TypeScript console with a public landing page, API-key login, and overview, endpoints, send event, deliveries, delivery detail, dead letters, quarantine, dry run, failure insights, request bin, and settings routes.
- Added shared loading, empty, and error states, endpoint health and signing-secret management, request-bin signature verification, delivery replay, quarantine actions, and actual daily summary chart data.
- Added a tenant-scoped, paginated delivery listing with a status filter and event/endpoint labels so the all-deliveries view does not reuse the dead-letter API.
- Added Tailwind setup, Radix Dialog primitives with token-styled components, React Router, TanStack Query, Recharts, lucide-react, Framer Motion, Sonner, and locally bundled DM Sans and IBM Plex Mono fonts.
- Added two Vitest/Testing Library smoke tests and a GitHub Actions frontend job. `npm ci`, `npm test`, and `npm run build` completed locally; 2 tests passed and npm reported no dependency vulnerabilities.
- Added a Testcontainers integration test for tenant-scoped delivery listing and status filtering. Tests written, NOT executed locally because Docker is unavailable.

### Five key design decisions

1. Keep the browser app separate from Spring while calling the existing backend routes directly.
2. Keep API keys only in session storage and avoid local storage so keys disappear when the browser session ends.
3. Use TanStack Query for remote data and invalidation after actions instead of duplicating a second local data model.
4. Render chart values only from the tenant summary API; use empty states when the backend has no records.
5. Split larger vendor libraries into their own chunks and honor reduced-motion preferences.

### CI failures

- Run [52114954100](https://github.com/dhruvtiwari01/dakiya/actions/runs/52114954100) failed in the backend integration suite; the frontend job passed.
  - The rate-limit test expected an error detail while Spring returned an empty body. The API now returns a small `{status, detail}` response for `ResponseStatusException`; the test checks both fields.
  - The expiry cleanup fixture created its endpoint after setting the tenant expiry in the past. It now creates the data first, then marks the tenant expired.
  - The private-path test passed a syntactically valid inbox token path, which the explicit built-in receiver exception correctly allowed. It now checks a non-inbox path.
  - The delivery test's local HTTP receiver returned 200 without writing a captured request to the inbox table. The local receiver now invokes the inbox service with the request it received before replying.
- Run [52115502994](https://github.com/dhruvtiwari01/dakiya/actions/runs/52115502994) still failed because Spring's default `ResponseStatusException` handling left the response body empty, so `$.status` was absent. Added `ApiExceptionHandler` to return the status and safe reason in a JSON body, and restored an assertion for the expected 429 detail.

### Interview questions

1. **Why use `sessionStorage` for the API key?** It is available to the active tab but is cleared when that browser session ends, reducing how long a demo key stays in the browser.
2. **Why is server state kept in TanStack Query?** Query caching and invalidation make updates consistent across related pages without hand-maintaining duplicate copies of API data.
3. **Why does the chart use the summary endpoint?** It keeps the numbers tied to persisted tenant deliveries and avoids presenting sample values as real workspace activity.

## Stage 8C — frontend usability

### Built

- Changed the default theme to light with the requested neutral, blue, and amber tokens. Added persistent Light, Dark, and System choices; System follows `prefers-color-scheme` only when selected.
- Raised body, table, button, navigation, label, and caption sizes and set minimum control hit areas. Added visible focus rings.
- Added a lazy-loaded in-memory sample API with seeded endpoints, deliveries, attempt timelines, failures, quarantine, and inbox data. Endpoint creation, event sending, replay, quarantine release/discard, dry runs, failure analysis, inbox verification, and secret rotation operate within that sample store. A persistent banner states that no data is sent anywhere.
- Added login guidance, return-to-route authentication, normalized API errors, an unreachable-server message and connection indicator. Corrected the event delivery query path to `/api/events/{eventId}/deliveries` to match `DeliveryQueryController`.
- Organized the browser application under `frontend/` and updated the workflow and development instructions to use that project root. Added a Vite development proxy to `http://localhost:8080` by default and configured development CORS for `http://localhost:5173`. Production CORS still requires the explicit environment allowlist.
- Added Vitest coverage for all 12 workspace routes in sample mode, no-network sample entry, landing anchors, the light default, login guidance, unreachable-server handling, and rejected API keys. The local Vitest run completed with 8 tests passing; the Vite production build also completed.

### Design decisions and limitations

1. The sample adapter is imported dynamically and selected before any `fetch`, keeping sample data separate from real tenant responses and avoiding backend/receiver traffic.
2. The sample store exists only in memory. A refresh starts from its seed, so examples cannot be mistaken for persisted deliveries.
3. Authentication return paths are carried in router state so query filters and fragments survive the login redirect without putting credentials in URLs.
4. The Vite proxy handles local API calls; production direct-origin calls use `VITE_API_BASE_URL` and the backend allowlist.
5. The requested development CORS default is the only backend configuration change in this stage; no service or API behavior changed.

### CI failures

- None recorded for Stage 8C at the time this entry was written.

### Interview questions

1. **Why is sample mode an API adapter instead of a collection of page-specific mocks?** One adapter keeps all pages on the same request path and makes the no-network boundary explicit.
2. **Why does System theme need a separate stored value?** It distinguishes an intentional system-following preference from the light default, so the first visit never unexpectedly becomes dark.
3. **Why preserve the original route in router state?** Users land back on the filtered or detailed page they wanted after authenticating.

## Repository organization

- Kept each build root with its module: `frontend/`, `backend/`, and `sdk/receiver-java/`. Shared Compose infrastructure and environment examples remain at the repository root.
- Grouped design decisions, shared signature vectors, stage history, and runtime setup under `docs/architecture/`, `docs/api/`, `docs/development/`, and `docs/deployment/` respectively.
- Updated the GitHub Actions SDK working directory and the backend/SDK test-vector paths. No backend application behavior or database migrations changed.
- Local verification: frontend `npm ci`, `npm test` (8 tests), and `npm run build` completed; SDK Maven `verify` completed (5 tests). Backend Maven compiled main and test sources and ran 16 unit tests; its 5 Testcontainers integration test classes could not start because Docker is unavailable.
