# activity-service

Records the platform-wide audit log and delivers in-app notifications (see `architecture/services/activity-service.md`). It records the audit log (UC-ACTIVITY-001, package `audit`), which staff query (UC-ACTIVITY-003), and stores and serves notifications (UC-ACTIVITY-007, package `notification`). It creates notifications from business events (UC-ACTIVITY-004) and about warehouse tasks (UC-ACTIVITY-005). Sellers see the history of their own data in a restricted view (UC-ACTIVITY-002).

| Item | Value |
|---|---|
| Package | `com.wfp.activity` (technical code in `com.wfp.activity.common`) |
| Stack | Java 25, Spring Boot 4.2.x, Maven (`mvnw`), PostgreSQL 18 + Flyway, Kafka, Keycloak JWT |
| Port | 8088 |
| Local defaults | database `activity_db`, Kafka `localhost:9094`, realm `warehouse` |
| Database roles | `activity_owner` (Flyway only), `activity_app` (runtime), ADR-0018 |

## Audit log

`audit.AuditRecordedListener` consumes `audit.events` and writes one `audit_entry` row per event. The table is append-only: the application role has `SELECT` and `INSERT` only, and triggers reject `UPDATE`, `DELETE` and `TRUNCATE` for every role. A duplicate is stopped by the inbox and, after its 30-day purge, by the unique `event_id`. An event that can never be stored (missing or malformed field, a value longer than its column, U+0000) goes to `audit.events.dlt` without retries. `details` over 16 KB are replaced by `{"truncated": true}`; absent `details` are stored as `{}`. Other event types on the topic are ignored.

**Database outage** (exception to TL-9 for `audit.events` only, UC-ACTIVITY-001 E2): the listener has its own container factory (`audit.AuditConsumerConfig`). While the database is unavailable (`audit.DatabaseFailures`: every SQL or transaction failure except SQLState classes 22, 23 and 54) a record is retried without limit, with a back-off from 1 s doubling to 30 s (`activity.audit.database-retry.initial-interval` / `max-interval`, at most 60 s so that the consumer stays in its group). Consumption pauses and catches up afterwards. Data the database refuses, and failures that do not come from the database, keep the 3 attempts of TL-9 and are then dead-lettered. The outage is visible as the gauge `audit_consumer_database_unavailable` (1 while paused) and as a `WARN` at its start and every 5 minutes, with an `INFO` at its end; Hibernate and Hikari add their own warnings per attempt. A service that cannot reach the database while **starting** does not start at all and consumes nothing until it is restarted.

**Limit:** events wait on the topic, and dead letters on `audit.events.dlt`, only as long as the topic keeps them. No retention is configured, so the broker default of **7 days** applies: a longer outage still loses audit entries.

The other topics of this service keep TL-9: their events are dead-lettered after 3 attempts also during an outage.

Staff read it with `GET /api/v1/ops/audit-entries` and `/{entryId}` (UC-ACTIVITY-003). Admins see everything; managers the entries of their warehouses and those without a warehouse, nothing with an empty `warehouse_ids` claim. Totals are exact (BR-5), so the count of a broad list grows with the table; the page itself is read through the indexes of `architecture/database/activity-service.md`. `resourceId` without `resourceType` and `action` alone have no index of their own.

Sellers read `GET /api/v1/audit-entries` (UC-ACTIVITY-002): entries with their token's `seller_id` whose action is on the allowlist `activity.audit.seller-visible-actions` in `application.yml`, with `id`, `action`, `resourceType`, `resourceId`, `occurredAt` and `actorRoles` only. `details`, actor IDs, warehouse data and trace IDs are not even selected. The list is deny-by-default: a new action is hidden until it is added, and a change (restart needed; `ACTIVITY_AUDIT_SELLERVISIBLEACTIONS` replaces the whole list) also applies to old entries. Every role but `SELLER` gets `403`, an admin also with a seller role on top. Pages come from `ix_audit_entry_seller`, or `ix_audit_entry_resource` when a resource is given.

## Notifications

`GET /api/v1/notifications` (filter `read`, newest first), `GET .../unread-count`, `POST .../{id}/mark-read`, `POST .../mark-all-read`. A notification is stored once per audience (a user, a seller, a role, or a role in a warehouse); `notification.AudienceKeys` derives the caller's keys from the token at read time, so `ADMIN` is not unrestricted here. Read state is a row per user in `notification_read`. A notification outside the caller's audience is `404`. The list reads one ordered index range per audience key: a single `IN (...)` makes PostgreSQL walk the creation time index and read the whole table for a caller with few notifications.

Creating them (UC-ACTIVITY-004 and 005): one `*NotificationListener` per consumed topic turns an event into `NotificationDraft`s; `EventNotifications` does inbox, text and insert (`dedup_key` = `<eventId>:<type>`). Events that notify nobody leave no inbox row. The texts are in `src/main/resources/notification-messages.properties`; a longer text is cut with an ellipsis. A missing or unusable field sends the event to `<topic>.dlt` without retries.

| Topic | Events that notify |
|---|---|
| `seller.seller-application.events` | application submitted (all Admins), approved and rejected (the applicant) |
| `inbound.inbound-shipment.events` | received with a discrepancy, completed (the seller, like all below) |
| `inventory.stock.events` | stock adjusted, low stock |
| `inventory.quarantine-lot.events` | lot created, lot disposed |
| `fulfillment.fulfillment-order.events` | order put on hold, shipped |
| `warehouse.task.events` | task created or assigned (the assignee), task without a worker (the managers of its warehouse) |

Task notifications follow each event as it arrives: an earlier assignee keeps the notification of a task that has moved on, nobody is told why it moved, and many reassignments at once mean one notification per task. A new task with an assignee who has no user ID notifies nobody (inbox row and warning); a `TaskAssigned` without one is dead-lettered, since warehouse-service only assigns active members, and those have a login. The service keeps no staff data: managers are matched from the `warehouse_ids` of their token when they read, so a change of warehouses applies to older notifications too.

## Quarantine reminder

A consumed `QuarantineLotCreated` also schedules a row in `scheduled_reminder`, due 14 days after the lot's `createdAt` (`activity.reminders.quarantine-decision-delay`); `QuarantineDispositionDecided` cancels it, or leaves a cancelled tombstone if it arrives first. `ReminderJob` runs every `activity.reminders.interval` (`PT1M`) and sends each due reminder once, in its own transaction, locked with `SKIP LOCKED`; one that fails stays pending and is tried again. The first run is `activity.reminders.initial-delay` (`PT5M`) after the start, so that decisions made during a downtime can be consumed first. Lots whose creation event was consumed before this feature have no reminder.

## Retention

`common.retention.RetentionJob` runs daily (`activity.retention.cron`, default 03:15) and deletes in batches of `activity.retention.batch-size` (1000), one transaction each:

| Rows | Deleted | Setting (default) |
|---|---|---|
| `notification`, with its `notification_read` | older than 90 days | `activity.retention.notification` (`P90D`) |
| `scheduled_reminder`, sent or cancelled (never pending) | 90 days after finishing | `activity.retention.finished-reminder` (`P90D`) |
| `processed_event` | older than 30 days | `activity.retention.inbox` (`P30D`) |
| `audit_entry` | never (ADR-0015) | none |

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

Docker image: `docker build -t activity-service .`

## Patterns

The technical code is a copy of the reference implementation; the rules for security, errors, correlation, inbox, retention, OpenAPI and feature slices are described in [`services/catalog-service/README.md`](../catalog-service/README.md). Differences:

| Topic | In this service |
|---|---|
| No outbox, idempotency or audit publisher | The service publishes no events, emits no audit events of its own and its only write APIs (mark read) are naturally idempotent (`architecture/database/activity-service.md`). The only technical table is `processed_event`; the retention job purges it after 30 days (see Retention). Kafka producer settings remain for the dead-letter topics of consumers. |
| Authorization | Default rules of the filter chain: `/api/v1/ops/**` requires `WAREHOUSE_MANAGER` or `ADMIN` (workers have no audit access); `/api/v1/audit-entries/**` requires `SELLER`; `/internal/**` is closed for everybody because the service has no endpoint for other services; `/api/v1/notifications/**` is open to every authenticated user, also without a role (TL-10); every other request requires one of `SELLER`, `WAREHOUSE_WORKER`, `WAREHOUSE_MANAGER` or `ADMIN`. The technical role `SERVICE` gets `403`; tokens without a platform role get `403` everywhere except the notification endpoints. Endpoints still declare their own `@PreAuthorize` and filter by seller, audience and `CurrentUser.warehouseScope()`. A future staff endpoint under `/api/v1/ops/**` for workers must widen the rule here. |

## Compose profile `activity`

Defined in `infra/docker-compose.yml` (profiles `activity` and `apps`), from the repository root:

```
cp infra/.env.example infra/.env      # once; gitignored
docker compose -f infra/docker-compose.yml --profile activity up -d --build --wait
docker compose -f infra/docker-compose.yml --profile "*" down -v   # without --profile the service container keeps running
```

It builds this folder, starts PostgreSQL, Kafka and Keycloak first (healthy), and publishes port 8088 (`ACTIVITY_HOST_PORT`). `mem_limit` is 384 MB. Inside Docker the service uses `ACTIVITY_DB_URL=jdbc:postgresql://postgres:5432/activity_db` and `KAFKA_BOOTSTRAP_SERVERS=kafka:9092`. Token validation works as for catalog-service: the issuer stays `http://localhost:8180/realms/warehouse` and is validated, the signing keys are fetched from `keycloak:8180`.
