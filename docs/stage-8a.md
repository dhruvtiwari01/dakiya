# Stage 8A — demo workspace and safe receiver

## Built

- Added public `POST /api/demo-tenants`. It returns an API key once, an inbox URL, and an expiry. Demo creation is rate limited per source IP in Redis and protected by a PostgreSQL advisory lock and a configurable live-tenant cap.
- Demo tenants expire after 24 hours by default. The API profile periodically removes expired demo rows and their associated data in batches. Expired keys stop authenticating immediately, even before cleanup.
- Demo quotas cap endpoints, accepted events per UTC day, and JSON payload bytes. The tenant row is locked while enforcing quotas, so concurrent creates do not exceed the limits. Idempotent duplicate event requests are checked before the daily quota.
- Added a per-tenant request inbox at `POST /inbox/{token}`, with authenticated APIs to get its URL, list recent requests, and verify a captured delivery signature against the tenant's endpoint secrets. Captured request bodies are size limited; authorization, cookie, and API-key headers are redacted.
- The built-in inbox URL is an explicit, exact-origin/path exception to private-address blocking; other URLs on that host still receive normal SSRF checks. DNS resolution is checked again by the sender.
- Added the tenant-scoped summary API for success rate, p95 attempt latency, pending queue count, queue lag, recent failures, and seven daily delivery buckets. These are computed from the tenant's own delivery tables.
- The summary includes a completed-delivery count so the UI can show an empty metric state instead of presenting a zero success rate or latency when there are no completed samples.
- Added configurable CORS for API routes and a `prod` profile that requires HTTPS, disallows local endpoints, rejects wildcard CORS, and binds the management server to loopback.

## Key decisions and trade-offs

1. Demo creation limits use both Redis and PostgreSQL: Redis limits repeated requests from one IP, while an advisory lock keeps the global live-demo cap correct across app instances.
2. Demo tenant quotas serialize on the tenant row. This adds a small per-tenant write lock so concurrent event requests cannot pass the same quota count.
3. Inbox captures keep a small bounded history per tenant and redact common credential headers; the captured payload remains available to its authenticated owner for debugging.
4. Only the configured inbox origin and token path bypass private-address rejection. The exception is not applied to other paths on the same host.
5. The summary activity chart comes from persisted delivery statuses. No example or fabricated delivery counts are displayed as operational data.

## Verification

- Six Stage 8A integration test methods are written in `StageEightAccessIntegrationTest` and use PostgreSQL/Redis Testcontainers plus a local `HttpServer` receiver. They cover demo limits/expiry, tenant quotas, inbox isolation and size bounds, SSRF exception boundaries, signature verification, and tenant-scoped summary data.
- Test sources compiled with `mvnw -DskipTests test-compile`. Tests written, NOT executed: Docker is not installed in this environment, so Testcontainers could not run here.

## Known limitations

- The API profile owns demo cleanup scheduling. Deployments that run only a worker profile must also run an API-profile instance for expiry cleanup; expired API keys are rejected regardless.
- The inbox is intended for development and demos. It stores received payloads until the bounded rolling history removes them and should not be used as long-term production storage.
