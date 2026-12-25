# inbound-service

Runs the inbound shipment from the seller's announcement through Receiving, Inspection and Put Away (see `architecture/services/inbound-service.md`). So far it has the technical code, the read models of products, warehouses and locations, the seller's shipments (`com.wfp.inbound.shipment`: create, edit, submit, cancel, list, view) and the staff view (`/api/v1/ops/inbound-shipments`: list, view, cancel, receive, inspect, put away; limited to the caller's warehouses, never drafts).

| Item | Value |
|---|---|
| Package | `com.wfp.inbound` (technical code in `com.wfp.inbound.common`) |
| Stack | Java 25, Spring Boot 4.2.x, Maven (`mvnw`), PostgreSQL 18 + Flyway, Kafka, Keycloak JWT |
| Port | 8083 |
| Local defaults | database `inbound_db`, Kafka `localhost:9094`, realm `warehouse` |
| Database roles | `inbound_owner` (Flyway only), `inbound_app` (runtime), ADR-0018 |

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

Runs unit tests and Testcontainers integration tests (needs Docker running; images `postgres:18`, `apache/kafka:4.1.0`), then the JaCoCo gate: **line coverage >= 75 %** (ADR-0013).

After an intended API change run `./mvnw test -Dtest=OpenApiDriftTest -Dopenapi.update=true`, then `npm run generate:api` in `frontend/`, and commit both diffs.

Docker image: `docker build -t inbound-service .`

## Patterns

Limits that protect the message size (TL-12a): at most 5,000 serialized units per shipment (create, edit, submit, receive) and 5,000 items per put-away request. The producer accepts 10 MB (`max.request.size`), like the broker in `infra/docker-compose.yml`; a broker with the default of 1 MB refuses large events and the outbox relay stops at the first one.

The technical code is a copy of the reference implementation; the rules for security, errors, correlation, outbox, inbox, idempotency, audit, retention, OpenAPI and feature slices are described in [`services/catalog-service/README.md`](../catalog-service/README.md). Differences:

| Topic | In this service |
|---|---|
| Authorization | Default rules of the filter chain: `/api/v1/ops/**` requires `WAREHOUSE_WORKER`, `WAREHOUSE_MANAGER` or `ADMIN`; `/api/v1/inbound-shipments/**` requires `SELLER` or `ADMIN`; `/internal/**` is closed for everybody until the first endpoint for other services exists; every other request requires one of those four roles. The technical role `SERVICE` gets `403`, as do tokens without a platform role. Endpoints still declare their own `@PreAuthorize` (for example, `ADMIN` only reads the seller view) and filter by seller and by `CurrentUser.warehouseScope()`. |
| Outbox | `send-timeout` is 20 s, longer than the producer's `delivery.timeout.ms` (15 s), so the relay does not resend a record that can still be delivered. Delivery stays at-least-once. |
| Search | No `pg_trgm` and no `plan_cache_mode` setting: the data model uses no trigram index. |

## Read models and backfill (UC-INBOUND-011)

`com.wfp.inbound.readmodel` keeps `product_summary`, `warehouse_summary` and `location_summary` up to date from the events of catalog-service and warehouse-service. A row changes only if the snapshot has a higher `version`.

- **On start**, every table that is empty is filled in the background from the owner's `/internal/v1/...` endpoint, with the service's own client-credentials token (`INBOUND_SERVICE_CLIENT_SECRET`). If the owner does not answer, a `WARN` is logged and the service tries again every 30 seconds.
- **By hand**: set `READ_MODEL_BACKFILL=force` and restart. All tables are read again and newer rows stay. Do this when the service was stopped before the log line `Backfill of <table> finished`, because a partly filled table does not count as empty. Remove the setting afterwards.

## Inspection and attachment-service

An inspection with photos asks attachment-service (`ATTACHMENT_SERVICE_URL`) whether the IDs belong to the seller. While it cannot be reached, such a request gets `503`; inspections without photos do not need it.

## Compose profile `inbound`

Defined in `infra/docker-compose.yml` (profiles `inbound` and `apps`), from the repository root:

```
cp infra/.env.example infra/.env      # once; gitignored
docker compose -f infra/docker-compose.yml --profile inbound up -d --build --wait
docker compose -f infra/docker-compose.yml --profile "*" down -v   # without --profile the service container keeps running
```

It builds this folder, starts PostgreSQL, Kafka and Keycloak first (healthy), and publishes port 8083 (`INBOUND_HOST_PORT`). `mem_limit` is 384 MB. Inside Docker the service uses `INBOUND_DB_URL=jdbc:postgresql://postgres:5432/inbound_db` and `KAFKA_BOOTSTRAP_SERVERS=kafka:9092`. Token validation works as for catalog-service: the issuer stays `http://localhost:8180/realms/warehouse` and is validated, the signing keys are fetched from `keycloak:8180`.
