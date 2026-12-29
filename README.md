# Dakiya

[![verify](https://github.com/dhruvtiwari01/dakiya/actions/workflows/verify.yml/badge.svg?branch=main)](https://github.com/dhruvtiwari01/dakiya/actions/workflows/verify.yml)

Dakiya is a webhook delivery platform built with Java 21, Spring Boot, PostgreSQL, and Redis.

Default passwords in local config are for development only.

## Repository layout

- `backend/` contains the Spring Boot API and worker. Flyway migrations stay in `backend/src/main/resources/db/migration` so they are versioned and packaged with the application.
- `frontend/` contains the Vite, React, and TypeScript console.
- `sdk/receiver-java/` contains the plain Java receiver SDK.
- `docs/architecture/` contains design decisions, `docs/api/` contains shared API test vectors, `docs/development/` contains stage notes, and `docs/deployment/` documents runtime setup. `docker-compose.yml` runs local infrastructure.
- Module-specific commands are in [`frontend/README.md`](frontend/README.md), [`backend/README.md`](backend/README.md), and [`sdk/receiver-java/README.md`](sdk/receiver-java/README.md).

## Stage 1 local setup

1. Copy `.env.example` to `.env` and set a base64 encoded 32-byte `DAKIYA_ENCRYPTION_KEY`.
2. From the repository root, start infrastructure with `docker compose up -d postgres redis`.
3. Set the database and Redis environment variables in the current shell, change to `backend/`, then run `./mvnw spring-boot:run` (Windows: `mvnw.cmd spring-boot:run`).
4. Open `http://localhost:8080/swagger-ui.html` for the API reference.

The first `POST /api/tenants` call creates a tenant and returns an API key once. Send it as `Authorization: Bearer <key>` to manage endpoints and ingest events. Endpoint creation similarly returns its signing secret once.

Tests use PostgreSQL and Redis Testcontainers and need Docker. From `backend/`, run `./mvnw verify` (Windows: `mvnw.cmd verify`).

## Stage 2 worker

The API profile is active by default. From `backend/`, start a worker-only process with `SPRING_PROFILES_ACTIVE=worker ./mvnw spring-boot:run` (Windows PowerShell: `$env:SPRING_PROFILES_ACTIVE='worker'; .\mvnw.cmd spring-boot:run`). For a combined process, activate `api,worker`. Local HTTP and loopback endpoints are rejected unless `DAKIYA_ALLOW_HTTP_ENDPOINTS` and `DAKIYA_ALLOW_LOCAL_ENDPOINTS` are explicitly enabled for local testing.

## Stage 2 — done

- Claims ready deliveries with PostgreSQL `FOR UPDATE SKIP LOCKED`, records an attempt, and commits before making the HTTP request.
- Sends deliveries on virtual threads with connect/read timeouts and redirects disabled. DNS results are revalidated at connection time; local endpoints require explicit development settings.
- Records status, latency, and error type for each attempt. Receiver response bodies are not stored.
- Retries failures with exponential backoff and jitter, marks exhausted deliveries `DEAD`, and recovers expired worker leases.
- Returns HTTP 409 when a tenant reuses an idempotency key with different JSON payload content.
- The GitHub Actions suite ran 16 tests with no failures, errors, or skips.

## Stage 3 — done

- Signs each delivery with HMAC-SHA256 over the timestamp and exact JSON body bytes. Requests carry `Dakiya-Event-Id`, `Dakiya-Timestamp`, and a comma-compatible `Dakiya-Signature` header.
- Provides tenant-scoped, paginated delivery queries by event or endpoint, attempt details, and a dead-letter listing.
- Replays deliveries as new rows linked to their originals. Single replay has a cooldown; bulk replay supports event type, endpoint, time range, status, and a configured maximum batch size.
- GitHub Actions ran 23 tests with no failures, errors, or skips. Tests were not executed locally.

## Stage 4 — done

- Stores per-endpoint circuit state in PostgreSQL. The tenant-scoped `GET /api/endpoints/{id}/health` endpoint reports CLOSED, OPEN, or HALF_OPEN.
- Limits endpoint sends with an atomic Redis Lua token bucket. Capacity and refill rate can be set when creating or updating an endpoint; defaults come from environment configuration.
- Defers open-circuit and rate-limited deliveries without consuming an attempt.
- Preserves event ordering for matching endpoint and ordering key values. Different keys can run concurrently.
- GitHub Actions ran 27 tests with no failures, errors, or skips. Tests were not executed locally.

## Stage 5A — done

- Tenant claims are interleaved with configurable weights and capped by each tenant's in-flight limit.
- Endpoint concurrency uses Redis leases and AIMD adjustments; Retry-After supports delta-seconds and HTTP-date values.
- Tenant weights and in-flight caps are stored in PostgreSQL. Concurrency defaults are configured with `DAKIYA_CONCURRENCY_INITIAL`, `DAKIYA_CONCURRENCY_MAX`, and `DAKIYA_CONCURRENCY_SUCCESS_WINDOW`.
- The earlier Stage 5A CI run executed 31 tests. Two receiver-based Stage 5A audit cases were added afterward and are included in the combined Stage 5 CI verification below.

## Stage 5B — done

- Endpoint signing secrets can be rotated through tenant-scoped APIs. The new secret is returned once; the prior active secret overlaps for `DAKIYA_SECRET_OVERLAP_HOURS` (default 24) and delivery signatures include all active versions in one comma-separated header.
- Secret metadata reports creation, expiry, and status without returning secret values. Old secrets can be retired early, and the worker profile retires expired rows on a scheduled job.
- Events are quarantined after a delivery becomes DEAD or payload responses 400/422 occur on `DAKIYA_QUARANTINE_ENDPOINT_THRESHOLD` distinct endpoints (default 2). Remaining queued deliveries are paused; tenant-scoped APIs list, release, or discard quarantined events.
- Stage 5B integration tests use PostgreSQL/Redis Testcontainers and local HTTP receivers. Tests are written, NOT executed locally; they were verified in the combined CI run below.

## Stage 5C — done

- `POST /api/dry-runs` sends up to 50 tenant-owned events to a validated test URL, signs them with a fresh one-time secret, and records each status, latency, and failure category. It does not create or update real deliveries, attempt logs, circuit breakers, or endpoint rate-limit state. A Redis tenant rate limit is configured by `DAKIYA_DRY_RUN_MAX_PER_MINUTE`.
- Worker attempts store a failure category. `GET /api/endpoints/{id}/failure-breakdown?from=...&to=...` returns category counts, the most common category, and its static suggested fix.
- Stage 5C tests include local receiver and Testcontainers coverage. Tests are written, NOT executed locally; they were verified in the combined CI run below.

## Stage 5D — done

- Added the plain Java 21 receiver SDK under `sdk/receiver-java/`. It verifies current and overlapping signatures, enforces timestamp tolerance, and includes an expiring in-memory event idempotency store.
- Backend and SDK signing tests read the shared known HMAC vector from `docs/api/signature-test-vectors.json`.
- The GitHub Actions workflow verifies both Maven projects. The SDK's 5 tests ran locally with no failures; the backend Testcontainers suite was verified in the combined CI run below.

The combined Stage 5 GitHub Actions run `51955531855` executed 41 backend tests and 5 SDK tests with no failures, errors, or skips. Backend Testcontainers tests were not executed locally.

## What's next

- Stage 9: next planned project stage.

## Stage 8A — demo workspace and receiver

- Added expiring demo tenants with per-IP creation limiting, a shared live-demo cap, and configurable endpoint, daily event, and payload-size quotas.
- Added an authenticated request inbox with bounded retention, sensitive header redaction, and captured-signature verification. The built-in receiver is the only configured exception to endpoint private-address blocking.
- Added a tenant-scoped summary API with success rate, p95 attempt latency, pending count, queue lag, recent failures, and persisted daily activity buckets.
- Summary data includes a completed-delivery count so the console can show “no samples” for success rate and latency when there is nothing to measure.
- Added allowlisted CORS configuration and a `prod` profile that requires HTTPS, disables local endpoints, rejects wildcard CORS, and binds management endpoints to loopback.
- Six Testcontainers integration tests are written, NOT executed locally. Backend source and test-source compilation were verified; 16 backend unit tests ran. The full Maven run could not start Testcontainers because Docker is unavailable here.

## Stage 8B — web console

- Added a responsive React, Vite, TypeScript, Tailwind, Radix, and shadcn-style token-based console under `frontend/` with overview, endpoints, event sending, delivery details, dead letters, quarantine, failure insights, dry runs, request bin, and settings pages.
- The browser uses the tenant-scoped API. API keys stay in session storage, and signing secrets are shown only in one-time creation/rotation dialogs.
- Added tenant-scoped `GET /api/deliveries` with pagination and status filtering for the full delivery history view.
- Added Vitest and Testing Library coverage. `npm ci`, `npm test`, and `npm run build` completed locally; 2 tests passed and npm reported no dependency vulnerabilities.
- GitHub Actions runs frontend tests and a production build alongside the backend and receiver SDK checks.

Start the frontend after starting the API:

```sh
cd frontend
npm ci
npm run dev
```

Create a production frontend bundle with `npm run build` from `frontend/`. Run the SDK independently with `cd sdk/receiver-java` followed by `./mvnw verify` (Windows: `mvnw.cmd verify`).

For local development, Vite proxies `/api` and `/inbox` to `http://localhost:8080` by default. Copy `frontend/.env.example` to `frontend/.env.local` and set `VITE_API_PROXY_TARGET` to change that target, or set `VITE_API_BASE_URL` when the browser should call a different API origin directly. The default backend CORS allowlist includes `http://localhost:5173`; production uses only `DAKIYA_ALLOWED_ORIGINS`.

## Stage 8C — frontend usability

- The console defaults to a light, higher-contrast theme. The theme menu offers Light, Dark, and System and remembers the selection.
- Use **Explore with sample data** on the landing or login page to open a labeled browser-only workspace. Its in-memory API supports endpoint creation, event delivery history, replay, quarantine actions, dry runs, failure insights, request-bin examples, and signing-secret rotation. It never sends requests to Dakiya or to endpoint URLs. Reloading the page starts from the sample seed again.
- Real API errors are shown as readable messages. A server connection indicator and unreachable-server message include the configured API URL and a sample-mode shortcut. Protected page links take the user to login and preserve the requested route.
- The login page explains how to get a key. Start the API for a temporary live demo, paste a key from another Dakiya server, or use sample data without a server.

Frontend tests cover each workspace route in sample mode, the light default, login guidance, and unreachable-server handling. `npm test` and `npm run build` verify the browser app.

