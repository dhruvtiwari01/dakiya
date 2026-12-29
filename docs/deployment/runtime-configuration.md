# Runtime and deployment configuration

## Local services

`docker-compose.yml` stays at the repository root because it starts shared PostgreSQL and Redis services. Copy the root `.env.example` to `.env`, set `POSTGRES_PASSWORD` and `DAKIYA_DATABASE_PASSWORD`, and provide a base64 encoded 32-byte `DAKIYA_ENCRYPTION_KEY` before starting the backend. Flyway migrations are packaged from `backend/src/main/resources/db/migration`.

## Browser and API origins

The frontend has its own `frontend/.env.example`. In development, Vite proxies `/api` and `/inbox` to the configured `VITE_API_PROXY_TARGET` (default `http://localhost:8080`). A deployment that serves the frontend from a different origin can set `VITE_API_BASE_URL`; the backend `DAKIYA_ALLOWED_ORIGINS` value must include that browser origin. The `prod` Spring profile requires HTTPS endpoint URLs, disables local endpoints, rejects wildcard CORS, and binds management endpoints to loopback.

## Continuous integration

`.github/workflows/verify.yml` checks the backend from `backend/`, the independent receiver SDK from `sdk/receiver-java/`, and the frontend from `frontend/`. No provider-specific deployment manifest is present in this repository; the Compose file is for local PostgreSQL and Redis infrastructure.
