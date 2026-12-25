# seller-service

Onboards sellers (application, approval or rejection) and keeps the seller's business profile (see `architecture/services/seller-service.md`). Implemented so far: submit an application and view its status, and the Admin's list, view, approve and reject (UC-SELLER-001 to 005, package `application`). Approval creates the seller (package `seller`) and a `PENDING` Keycloak sync job (package `provisioning`) and a background worker pushes it to Keycloak (UC-SELLER-006, see [Keycloak provisioning](#keycloak-provisioning)).

| Item | Value |
|---|---|
| Package | `com.wfp.seller` (technical code in `com.wfp.seller.common`) |
| Stack | Java 25, Spring Boot 4.2.x, Maven (`mvnw`), PostgreSQL 18 + Flyway, Kafka, Keycloak JWT |
| Port | 8081 |
| Local defaults | database `seller_db`, Kafka `localhost:9094`, realm `warehouse` |
| Database roles | `seller_owner` (Flyway only), `seller_app` (runtime), ADR-0018 |

Kafka messages: the producer (outbox relay and dead letters) accepts 10 MB (`max.request.size`), like the broker in `infra/docker-compose.yml` (`architecture/services/events.md`).

## Run locally

Requires the infrastructure from `infra/` (PostgreSQL, Kafka, Keycloak) and `JAVA_HOME` pointing to JDK 25.

```
cp .env.example .env        # fill in the passwords, load the variables into your shell / IDE run config
./mvnw spring-boot:run      # Windows: .\mvnw.cmd spring-boot:run
```

All settings are environment variables with local defaults (`src/main/resources/application.yml`; list in `.env.example`). Passwords have no default.
Health: `/actuator/health/liveness`, `/actuator/health/readiness`. OpenAPI: `/v3/api-docs`. Metrics: `/actuator/prometheus`.

## Build and test

```
./mvnw verify
```

Runs unit tests and Testcontainers integration tests (needs Docker running; images `postgres:18`, `apache/kafka:4.1.0`, `quay.io/keycloak/keycloak:26.4.0`), then the JaCoCo gate: **line coverage >= 75 %** (ADR-0013).

After an intended API change run `./mvnw test -Dtest=OpenApiDriftTest -Dopenapi.update=true`, then `npm run generate:api` in `frontend/`, and commit both diffs.

Docker image: `docker build -t seller-service .`

## Patterns

The technical code is a copy of the reference implementation; the rules for security, errors, correlation, outbox, inbox, idempotency, audit, retention, OpenAPI and feature slices are described in [`services/catalog-service/README.md`](../catalog-service/README.md). Differences:

| Topic | In this service |
|---|---|
| Authorization | The filter chain requires one of the platform roles (`SELLER`, `WAREHOUSE_WORKER`, `WAREHOUSE_MANAGER`, `ADMIN`, `SERVICE`) for every request. The only exception is the role-less group used by applicants: `POST /api/v1/seller-applications` and `GET /api/v1/seller-applications/me` accept any authenticated user. Keycloak's default roles do not count as a role. Endpoints still declare their own `@PreAuthorize`. |
| Inbox | The service consumes no events, so there is **no `processed_event` table** (`architecture/database/seller-service.md`). The inbox classes are present; the first consumer adds the table by migration (ADR-0018 6.2). `RetentionJob` purges it only if it exists. Inbox tests create it with `support/InboxIntegrationTestBase`. |
| Search | No `pg_trgm` and no `plan_cache_mode` setting: the data model uses no trigram index. |

## Compose profile `seller`

Defined in `infra/docker-compose.yml` (profiles `seller` and `apps`), from the repository root:

```
cp infra/.env.example infra/.env      # once; gitignored
docker compose -f infra/docker-compose.yml --profile seller up -d --build --wait
docker compose -f infra/docker-compose.yml --profile "*" down -v   # without --profile the service container keeps running
```

It builds this folder, starts PostgreSQL, Kafka and Keycloak first (healthy), and publishes port 8081 (`SELLER_HOST_PORT`). `mem_limit` is 384 MB. Inside Docker the service uses `SELLER_DB_URL=jdbc:postgresql://postgres:5432/seller_db` and `KAFKA_BOOTSTRAP_SERVERS=kafka:9092`. Token validation works as for catalog-service: the issuer stays `http://localhost:8180/realms/warehouse` and is validated, the signing keys are fetched from `keycloak:8180`.

## Keycloak provisioning

`KeycloakSyncWorker` gives the login account of an approved seller the attribute `seller_id` and the realm role `SELLER`. It uses the Keycloak Admin API with the client `seller-provisioning`; the settings are under `seller.provisioning` in `application.yml`. The client has no `realm-management` role and may map only `SELLER` (`infra/README.md`, ADR-0017 B1), so a local realm imported before that change must be recreated.

| Variable | Meaning |
|---|---|
| `KEYCLOAK_ADMIN_API_URL` | Base URL of Keycloak as seen by the service (default `http://localhost:8180`) |
| `SELLER_PROVISIONING_CLIENT_SECRET` | Secret of the client, see `infra/.env.example` |

A failed attempt is repeated after 10 s, then with doubled waits up to 15 min. After 10 failed attempts the job and the seller are `FAILED`. An admin can start the sync again in any state with `POST /api/v1/sellers/{sellerId}/retry-provisioning`. The user gets the new access with the next token.

## Sample data

With the Spring profile `dev` the service creates the seller `00000000-0000-7000-8000-000000000001` of the sample user `seller@example.test` (`infra/README.md`) at its first start. The Compose profile `seller` uses `dev`; without the profile nothing is created.
