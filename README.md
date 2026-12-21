# Dakiya

[![verify](https://github.com/dhruvtiwari01/dakiya/actions/workflows/verify.yml/badge.svg?branch=main)](https://github.com/dhruvtiwari01/dakiya/actions/workflows/verify.yml)

Dakiya is a webhook delivery platform built with Java 21, Spring Boot, PostgreSQL, and Redis.

Default passwords in local config are for development only.

## Stage 1 local setup

1. Copy `.env.example` to `.env` and set a base64 encoded 32-byte `DAKIYA_ENCRYPTION_KEY`.
2. From the repository root, start infrastructure with `docker compose up -d postgres redis`.
3. Set the database and Redis environment variables in the current shell, change to `backend/`, then run `./mvnw spring-boot:run` (Windows: `mvnw.cmd spring-boot:run`).
4. Open `http://localhost:8080/swagger-ui.html` for the API reference.

The first `POST /api/tenants` call creates a tenant and returns an API key once. Send it as `Authorization: Bearer <key>` to manage endpoints and ingest events. Endpoint creation similarly returns its signing secret once.

Tests use PostgreSQL Testcontainers and need Docker. From `backend/`, run `./mvnw verify` (Windows: `mvnw.cmd verify`).

## Stage 2 worker

The API profile is active by default. From `backend/`, start a worker-only process with `SPRING_PROFILES_ACTIVE=worker ./mvnw spring-boot:run` (Windows PowerShell: `$env:SPRING_PROFILES_ACTIVE='worker'; .\mvnw.cmd spring-boot:run`). For a combined process, activate `api,worker`. Local HTTP and loopback endpoints are rejected unless `DAKIYA_ALLOW_HTTP_ENDPOINTS` and `DAKIYA_ALLOW_LOCAL_ENDPOINTS` are explicitly enabled for local testing.

## Current scope

Stage 1 provides tenant and API-key setup, endpoint management, and idempotent event ingestion. Stage 2 adds delivery workers, attempts, retries, and lease recovery. Later stages add the other features described in the project plan.
