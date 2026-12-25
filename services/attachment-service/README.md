# attachment-service

Stores and serves photos and PDFs for any workflow and owns their metadata (ADR-0011; see
`architecture/services/attachment-service.md` and `architecture/database/attachment-service.md`). So far it offers
the **upload** (UC-ATTACHMENT-001), **reading** (UC-ATTACHMENT-002), **deleting** (UC-ATTACHMENT-003), the
internal **reference validation** (UC-ATTACHMENT-004), **linking** by events (UC-ATTACHMENT-005) and the
**clean-up** of orphaned and failed uploads (UC-ATTACHMENT-006).

| Item | Value |
|---|---|
| Package | `com.wfp.attachment` (feature in `com.wfp.attachment.attachment`, technical code in `.common`, object storage in `.storage`) |
| Stack | Java 25, Spring Boot, Maven (`mvnw`), PostgreSQL 18 + Flyway, Kafka, Keycloak JWT, MinIO through the AWS SDK |
| Port | 8087 |
| Local defaults | database `attachment_db`, Kafka `localhost:9094`, MinIO `localhost:9000`, realm `warehouse` (`infra/`) |
| Database roles | `attachment_owner` (Flyway only), `attachment_app` (runtime), ADR-0018 |

The cross-cutting patterns (security, errors, correlation and logging, outbox, inbox, idempotency, audit, retention,
OpenAPI, Lombok allowlist of ADR-0019) are copied from the reference implementation; their rules are described in
[`services/catalog-service/README.md`](../catalog-service/README.md).

Kafka messages: the producer (outbox relay and dead letters) accepts 10 MB (`max.request.size`), like the broker in `infra/docker-compose.yml` (`architecture/services/events.md`).

## Run locally

Requires the infrastructure from `infra/` (PostgreSQL, Kafka, Keycloak, MinIO) and `JAVA_HOME` pointing to JDK 25.

```
cp .env.example .env        # fill in the passwords and keys, load the variables into your shell / IDE run config
./mvnw spring-boot:run      # Windows: .\mvnw.cmd spring-boot:run
```

All settings are environment variables with local defaults (`src/main/resources/application.yml`; list in
`.env.example`). Passwords and storage keys have no default: the service does not start without the two
`ATTACHMENT_S3_*` keys. Health: `/actuator/health/liveness`, `/actuator/health/readiness` (does not check MinIO).
OpenAPI: `/v3/api-docs`. Metrics: `/actuator/prometheus`.

## Object storage

One bucket per environment (`warehouse-attachments`, created by `infra/`, not by the service), path-style access,
S3 API only (ADR-0011).

## Upload

`POST /api/v1/attachments`, `multipart/form-data` with the part `file` and, for staff, the field `sellerId`.

- JPEG, PNG, WebP or PDF, 1 byte to 10485760 bytes. The type is taken from the leading bytes and must equal the
  declared one. Only the signature is checked: whoever serves the file must send that type with `nosniff`.
- The file name is sanitised and only stored; the object key is `<sellerId>/<attachmentId>`.
- Parts are buffered on disk. The limits are `spring.servlet.multipart.*`; the request limit (11 MB) matches the
  gateway's `GATEWAY_MAX_REQUEST_SIZE`.
- The row is committed as `UPLOADING` before the object is written. A failed write gives `503` and
  `DELETED`/`UPLOAD_FAILED` (the object, if the store kept one, waits for the purge of deleted rows). After a crash
  or a database failure the row stays `UPLOADING`, which the API never shows, until the cleanup removes it.

## Read, download and delete

`GET /api/v1/attachments/{id}`, `GET .../content`, `DELETE /api/v1/attachments/{id}`.

- Only `UPLOADED` and `LINKED` rows exist for the API. A seller sees the own seller's uploads, and staff uploads only
  once `LINKED` (TL-30); everything else is the same `404`.
- The download is streamed without a database connection, with the stored type, `nosniff` and `inline`; images are
  also sandboxed by CSP. A missing object or unreachable storage is `503`. A failure after the first bytes leaves
  the response shorter than its `Content-Length`.
- Delete locks the row, so it serialises with another delete or with linking. The row is committed as `DELETED` (with
  the audit event) before the object is removed; if the removal fails, `object_deleted_at` stays empty for the purge.

## Reference validation (internal)

`POST /internal/v1/attachment-validations` with `{"sellerId": "...", "attachmentIds": ["..."]}` (1 to 100 IDs,
repeated values count), called by another service with the forwarded token of a staff user; `SELLER` and `SERVICE`
tokens are `403`. The gateway does not route `/internal/**`.

- The answer is `200` with a plain array `[{"attachmentId": "...", "valid": true}]`, one entry per distinct ID.
  Valid means: `UPLOADED` or `LINKED` and of that seller. Every other case is only `valid: false`.
- Valid attachments get `lastValidatedAt` (and a new `version`). Nothing is linked, so the uploader can still delete
  the attachment until the linking event arrives.

## Linking (events)

| Topic | Event | Reference type | Link time |
|---|---|---|---|
| `inbound.inbound-shipment.events` | `inbound.InboundShipmentInspected.v1` | `INBOUND_SHIPMENT` | `inspectedAt` |
| `fulfillment.fulfillment-order.events` | `fulfillment.FulfillmentOrderPacked.v1` | `FULFILLMENT_ORDER` | `packedAt` |
| `inventory.quarantine-lot.events` | `inventory.QuarantineLotCreated.v1` | `QUARANTINE_LOT` | `createdAt` |

Other event types are ignored without an inbox row. Every reference is stored; the metadata shows the one with the
earliest link time, whatever order the events arrive in. An ID that is unknown, deleted, still uploading or of another
seller is logged, counted (`attachment_link_rejected_total{reason}`) and acknowledged. An event without its required
fields goes to `<topic>.dlt` at once; other errors are retried first (TL-9).

## Clean-up

A daily job (`ATTACHMENT_CLEANUP_CRON`, default 03:30; periods and batch size under `attachment.cleanup.*`):

- deletes unlinked attachments uploaded more than 24 hours ago and never validated, or validated and uploaded more
  than 7 days ago (audited with `system:attachment-service`);
- gives up uploads still `UPLOADING` after 1 hour (`UPLOAD_FAILED`, not audited);
- removes the objects of all deleted rows that still have them, also after a failed removal or a crash.

It can run in several instances: rows are claimed with `SKIP LOCKED`, and removing an object twice is harmless. A
run that is missed or fails leaves its work to the next one.

## Build and test

```
./mvnw verify
```

Runs unit tests and Testcontainers integration tests (Docker must be running; images `postgres:18`,
`apache/kafka:4.1.0` and the MinIO image pinned in ADR-0011), then the JaCoCo gate: line coverage >= 75 % (ADR-0013).

- Kafka topics used by the tests are created up front (`IntegrationTestBase`); a test with its own topic calls
  `createTopics` before publishing.
- Cross-cutting security and error handling are exercised through the test-only `support/TestController`.
- After an intended API change: `./mvnw test -Dtest=OpenApiDriftTest -Dopenapi.update=true`, commit the diff and
  regenerate the frontend types (`npm run generate:api` in `frontend/`).

Docker image: `docker build -t attachment-service .`

## Database

`V1__technical_tables.sql` creates the technical tables of ADR-0018 (`outbox_event`, `processed_event`,
`idempotency_record`), `V2__attachment.sql` the `attachment` table, `V3__attachment_reference.sql` the references of linked
attachments (written by the linking, read by the metadata); no extensions. The app role gets DML on all tables, including later ones.

## Compose profile `attachment`

Defined in `infra/docker-compose.yml` (profiles `attachment` and `apps`), from the repository root:

```
cp infra/.env.example infra/.env      # once; gitignored
docker compose -f infra/docker-compose.yml --profile attachment up -d --build --wait
docker compose -f infra/docker-compose.yml --profile "*" down -v   # without --profile the service container keeps running
```

It builds this folder, starts PostgreSQL, Kafka, Keycloak and MinIO first (healthy), and publishes port 8087
(`ATTACHMENT_HOST_PORT`). `mem_limit` is 384 MB. Kafka is reached on the internal listener (`kafka:9092`), MinIO on
`minio:9000`. The token issuer stays `http://localhost:8180/realms/warehouse` and is validated; only the signing keys
are fetched from `keycloak:8180` inside the compose network. In the `apps` profile the gateway and inbound-service
reach the service through `ATTACHMENT_SERVICE_URL` (default: the published host port).
