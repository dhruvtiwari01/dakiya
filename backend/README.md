# Dakiya backend

The Spring Boot API and worker use the Maven Wrapper. From `backend/`, run `./mvnw spring-boot:run` (Windows: `mvnw.cmd spring-boot:run`) to start the API, or `./mvnw verify` to compile and run tests. Testcontainers integration tests require Docker.

Start PostgreSQL and Redis from the repository root with `docker compose up -d postgres redis`. Use the root `.env.example` as the variable reference. Compose loads a root `.env` file for service interpolation; Spring does not load that file, so export the backend variables into the backend process environment. See the [root setup guide](../README.md#stage-1-local-setup) for API key and endpoint setup.
