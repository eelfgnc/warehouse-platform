# inventory-service

The single source of truth for stock (see `architecture/services/inventory-service.md` and
`architecture/database/inventory-service.md`). Currently the **technical skeleton** only: no business endpoints,
tables, events or consumers yet.

| Item | Value |
|---|---|
| Package | `com.wfp.inventory` (technical code in `com.wfp.inventory.common`) |
| Stack | Java 25, Spring Boot, Maven (`mvnw`), PostgreSQL 18 + Flyway, Kafka, Keycloak JWT |
| Port | 8085 |
| Local defaults | database `inventory_db`, Kafka `localhost:9094`, realm `warehouse` (`infra/`) |
| Database roles | `inventory_owner` (Flyway only), `inventory_app` (runtime), ADR-0018 |

The cross-cutting patterns (security, errors, correlation and logging, outbox, inbox, idempotency, audit, retention,
OpenAPI, Lombok allowlist of ADR-0019) are copied from the reference implementation; their rules are described in
[`services/catalog-service/README.md`](../catalog-service/README.md).

## Run locally

Requires the infrastructure from `infra/` (PostgreSQL, Kafka, Keycloak) and `JAVA_HOME` pointing to JDK 25.

```
cp .env.example .env        # fill in the passwords, load the variables into your shell / IDE run config
./mvnw spring-boot:run      # Windows: .\mvnw.cmd spring-boot:run
```

All settings are environment variables with local defaults (`src/main/resources/application.yml`; list in
`.env.example`). Passwords have no default. Health: `/actuator/health/liveness`, `/actuator/health/readiness`.
OpenAPI: `/v3/api-docs`. Metrics: `/actuator/prometheus`.

## Build and test

```
./mvnw verify
```

Runs unit tests and Testcontainers integration tests (Docker must be running; images `postgres:18`,
`apache/kafka:4.1.0`), then the JaCoCo gate: line coverage >= 75 % (ADR-0013).

- Kafka topics used by the tests are created up front (`IntegrationTestBase`); a test with its own topic calls
  `createTopics` before publishing.
- Until the first business endpoint exists, security and error handling are exercised through the test-only
  `support/TestController`.
- After an intended API change: `./mvnw test -Dtest=OpenApiDriftTest -Dopenapi.update=true`, commit the diff and
  regenerate the frontend types (`npm run generate:api` in `frontend/`).

Docker image: `docker build -t inventory-service .`

## Database

`V1__technical_tables.sql` creates `pg_trgm` and the technical tables of ADR-0018 (`outbox_event`, `processed_event`,
`idempotency_record`). The app role gets DML on all tables, including later ones: a migration that adds an
append-only table (data model, section 1) must revoke `UPDATE`, `DELETE` and `TRUNCATE` on it.

## Compose profile `inventory`

Defined in `infra/docker-compose.yml` (profiles `inventory` and `apps`), from the repository root:

```
cp infra/.env.example infra/.env      # once; gitignored
docker compose -f infra/docker-compose.yml --profile inventory up -d --build --wait
docker compose -f infra/docker-compose.yml --profile "*" down -v   # without --profile the service container keeps running
```

It builds this folder, starts PostgreSQL, Kafka and Keycloak first (healthy), and publishes port 8085
(`INVENTORY_HOST_PORT`). `mem_limit` is 384 MB. Kafka is reached on the internal listener (`kafka:9092`). The token
issuer stays `http://localhost:8180/realms/warehouse` and is validated; only the signing keys are fetched from
`keycloak:8180` inside the compose network. In the `apps` profile the gateway reaches the service through
`INVENTORY_SERVICE_URL` (default: the published host port).
