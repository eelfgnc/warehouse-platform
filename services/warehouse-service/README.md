# warehouse-service

Manages warehouses, locations, warehouse staff and the task queue (see `architecture/services/warehouse-service.md`). Implemented so far: warehouses and the default inbound warehouse (UC-WAREHOUSE-001 to 005, package `warehouse`), locations (UC-WAREHOUSE-006 to 009, package `location`), creating, listing and viewing staff members (UC-WAREHOUSE-010 and 011), changing, deactivating and reactivating them and the Keycloak sync (UC-WAREHOUSE-012 to 014 and 017), resetting a password and retrying a provisioning (UC-WAREHOUSE-015 and 016, package `staff`), and the task queue with auto-assignment and the tasks of inbound shipments, fulfillment orders and quarantine lots (UC-WAREHOUSE-021 to 024, package `task`) listing, viewing, starting and manually assigning tasks (UC-WAREHOUSE-025 to 027), recording, listing and removing staff absences (UC-WAREHOUSE-018 to 020, package `staff`), and the start-of-day job with the reassignment on staff changes (UC-WAREHOUSE-028). Deactivating a location or changing its type needs inventory-service (`INVENTORY_SERVICE_URL`); without it these two answer `503`.

| Item | Value |
|---|---|
| Package | `com.wfp.warehouse` (technical code in `com.wfp.warehouse.common`) |
| Stack | Java 25, Spring Boot 4.2.x, Maven (`mvnw`), PostgreSQL 18 + Flyway, Kafka, Keycloak JWT |
| Port | 8084 |
| Local defaults | database `warehouse_db`, Kafka `localhost:9094`, realm `warehouse` |
| Database roles | `warehouse_owner` (Flyway only), `warehouse_app` (runtime), ADR-0018 |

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

Runs unit tests and Testcontainers integration tests (needs Docker running; images `postgres:18`, `apache/kafka:4.1.0`), then the JaCoCo gate: **line coverage >= 75 %** (ADR-0013).

After an intended API change run `./mvnw test -Dtest=OpenApiDriftTest -Dopenapi.update=true`, then `npm run generate:api` in `frontend/`, and commit both diffs.

Docker image: `docker build -t warehouse-service .`

## Patterns

The technical code is a copy of the reference implementation; the rules for security, errors, correlation, outbox, inbox, idempotency, audit, retention, OpenAPI and feature slices are described in [`services/catalog-service/README.md`](../catalog-service/README.md). Differences:

| Topic | In this service |
|---|---|
| Authorization | `/internal/**` requires the technical role `SERVICE`; user tokens get `403`. Every other request requires `WAREHOUSE_WORKER`, `WAREHOUSE_MANAGER` or `ADMIN`: sellers, the technical role and tokens without a platform role get `403`. Endpoints still declare their own `@PreAuthorize`. |
| Warehouse scope | Use `staff/CallerWarehouseScope`, not the token claim: this service owns the memberships, so changes count at once and inactive staff have no scope (ADR-0017 A5, TL-11). |
| Audit | `record(...)` has an overload with `warehouseId`; use it for every resource of one warehouse. |
| Database | `V1` also creates the `btree_gist` extension (`architecture/database/warehouse-service.md`, section 1). |
| Outbox | `send-timeout` is 20 s, longer than the producer's `delivery.timeout.ms` (15 s), so the relay does not resend a record that can still be delivered. Delivery stays at-least-once. |
| Search | No `pg_trgm` and no `plan_cache_mode` setting: the data model uses no trigram index. |

## Staff accounts in Keycloak

`POST /api/v1/staff-members` uses the client `warehouse-provisioning` (ADR-0017 B1): `KEYCLOAK_ADMIN_API_URL` (default `http://localhost:8180`) and `WAREHOUSE_PROVISIONING_CLIENT_SECRET`. Without them the service runs, but creating staff answers `503` and the record stays `PROVISIONING`. The temporary password is in the first answer only; it is not stored, logged or replayed. In the realm export the client may map only `WAREHOUSE_WORKER` and `WAREHOUSE_MANAGER` and has no `realm-management` role; what it can still do with a leaked secret is described in [`infra/README.md`](../../infra/README.md#keycloak-adr-0008-adr-0017).

`POST /api/v1/staff-members/{id}/reset-password` sets a new temporary password for the linked user and ends its sessions. `POST .../retry-provisioning` creates the account of a `PROVISIONING` member with the current data (new password; a user left over from a failed attempt under a former username is deleted, found by its `staff_record_id` marker) and, for a linked member, queues the sync again without a password. While a retry talks to Keycloak it holds the lease of the sync job: another retry, a change of the username and a deactivation get `409 CONCURRENT_MODIFICATION`.

Later changes (names, e-mail, role, warehouses, deactivation, reactivation) are committed with a job in `keycloak_sync_job` and pushed by a worker on every instance (`warehouse.provisioning.sync.*`): it leases one job at a time, calls Keycloak without a database transaction and records the result against the revision it read, so a change made during a push is pushed next. After 10 failed attempts (backoff 10 s doubling, at most 15 min) the job is `FAILED` and `STAFF_KEYCLOAK_SYNC_FAILED` is audited; a new change starts it again. The e-mail address is written last, so a clash with another account does not stop a deactivation. Tests switch the schedule off (`IntegrationTestBase`) and run the worker themselves.

`KeycloakStaffIntegrationTest` (staff flows and the permissions of the client) needs the image `quay.io/keycloak/keycloak:26.4.0` and reads `infra/keycloak/warehouse-realm.json`.

## Tasks

Tasks are opened and closed only by events, one listener per topic: `task/inbound` (`inbound.inbound-shipment.events`), `task/fulfillment` (`fulfillment.fulfillment-order.events`, `PICKING` and `PACKING`) and `task/quarantine` (`inventory.quarantine-lot.events`, `DISPOSAL`). Each calls `SourceProgress` and `TaskLifecycleService`. All automatic assignment goes through `TaskAssignmentService`, under one transaction-scoped advisory lock. Lock order, to be kept by every new path: warehouse row, source context, task row, decision lock, staff row. Triggers that change staff (absences, deactivation, membership) must therefore commit before they call the engine, or lock in this order.

`POST /api/v1/tasks/{taskId}/start` and `.../assign` lock the warehouse, the task and then the staff row. They do not take the decision lock: they choose nobody from the open-task counts. A worker sees the tasks of their warehouses of which they are the current assignee; a list filtered by `sourceId` alone still uses the index on `(source_type, source_id, type)`. The admin list without any filter sorts all tasks: the data model has no index on `created_at` alone.

Absences (`staff/AbsenceService`) publish an application event, and `task/StaffAbsenceListener` moves tasks after the commit: a record takes the `ASSIGNED` tasks of the member in every warehouse where it covers today (that warehouse's time zone), a removal retries the unassigned tasks of the member's warehouses. Recording and removing lock the member row, which the engine share-locks before it assigns, so a decision either sees the absence or is committed before it and its task is moved. The note of an absence is in the API answers only, never in logs, events or audit entries.

The stored status of a source (shipment, order, lot) only moves forward: an event that is replayed late still closes its own task but opens no work the source has already passed, and only fills context data that is still missing. The cancellation of an order that has no `warehouseId` yet writes nothing: it has no task, and a context row needs a warehouse. Reactivating a warehouse retries its unassigned tasks after the commit; if the service stops in between, they wait for the next trigger.

## Staff changes and the start of day

Deactivation, a changed set of warehouses, reactivation of a worker and the role change from manager to worker publish an application event; `task/StaffChangeListener` moves or retries tasks after the commit, like the absences. Each task is asked again under the locks, so a change that was undone meanwhile moves nothing.

`task/StartOfDayJob` (UC-WAREHOUSE-028) ticks every minute on every instance (`warehouse.start-of-day.tick`, on its own thread). An active warehouse is due from its `dayStartTime` on, both in its own time zone, and `start_of_day_run` lets one instance run it once per local date: the lease (`warehouse.start-of-day.lease`) is renewed before every task, and the number of the attempt keeps an instance that lost the run from writing it. A warehouse that was missed (service down, created, reactivated) runs at the next tick of the same date. A run with a failed task is `FAILED` and the next tick runs it again, as long as the date lasts. Rows are purged after 90 days.

The job first moves every `ASSIGNED` task whose assignee cannot do it today (absent on the business date, `INACTIVE`, or no member of the task's warehouse any more), with the reason `START_OF_DAY`, then retries the `UNASSIGNED` ones. So a reassignment that was interrupted after an absence, a deactivation or a removed membership is repeated at the next start of day.

## Compose profile `warehouse`

Defined in `infra/docker-compose.yml` (profiles `warehouse` and `apps`), from the repository root:

```
cp infra/.env.example infra/.env      # once; gitignored
docker compose -f infra/docker-compose.yml --profile warehouse up -d --build --wait
docker compose -f infra/docker-compose.yml --profile "*" down -v   # without --profile the service container keeps running
```

It builds this folder, starts PostgreSQL, Kafka and Keycloak first (healthy), and publishes port 8084 (`WAREHOUSE_HOST_PORT`). `mem_limit` is 384 MB. Inside Docker the service uses `WAREHOUSE_DB_URL=jdbc:postgresql://postgres:5432/warehouse_db` and `KAFKA_BOOTSTRAP_SERVERS=kafka:9092`. Token validation works as for catalog-service: the issuer stays `http://localhost:8180/realms/warehouse` and is validated, the signing keys are fetched from `keycloak:8180`.

## Sample data

With the Spring profile `dev` the service fills a database without warehouses at its start: warehouse `WH1` (`00000000-0000-7000-8000-000000000101`, default for inbound), the locations `RCV-01`, `A-01-01` to `A-01-05`, `Q-01`, `PCK-01` and `SHP-01`, and the sample manager and worker of `infra/README.md` as active staff of `WH1`. The normal events and audit entries are published. The Compose profile `warehouse` uses `dev`; without the profile nothing is created.
