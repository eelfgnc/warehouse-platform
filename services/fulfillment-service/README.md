# fulfillment-service

Runs outbound orders: standard fulfillment orders and return-to-seller orders, with picking, packing and shipping (see
`architecture/services/fulfillment-service.md` and `architecture/database/fulfillment-service.md`). So far sellers
can create standard orders, see their orders and retry an on-hold order, and the reservation results of
inventory-service are applied; a standard order can be cancelled; staff see the orders of their warehouses, and a
started picking task moves an order to `PICKING`, staff confirm the pick, record the packing and ship the order, and
managers and admins can correct carrier and tracking number afterwards.

| Item | Value |
|---|---|
| Package | `com.wfp.fulfillment` (technical code in `com.wfp.fulfillment.common`) |
| Stack | Java 25, Spring Boot, Maven (`mvnw`), PostgreSQL 18 + Flyway, Kafka, Keycloak JWT |
| Port | 8086 |
| Local defaults | database `fulfillment_db`, Kafka `localhost:9094`, realm `warehouse` (`infra/`) |
| Database roles | `fulfillment_owner` (Flyway only), `fulfillment_app` (runtime), ADR-0018 |

The cross-cutting patterns (security, errors, correlation and logging, outbox, inbox, idempotency, audit, retention,
OpenAPI, Lombok allowlist of ADR-0019) are copied from the reference implementation; their rules are described in
[`services/catalog-service/README.md`](../catalog-service/README.md).

Kafka messages: the producer (outbox relay and dead letters) accepts 10 MB (`max.request.size`), like the broker in `infra/docker-compose.yml` (`architecture/services/events.md`).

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
- Security and error handling are also exercised through the test-only `support/TestController`; the availability
  pre-check of inventory-service is stubbed by `support/InventoryStub`.
- After an intended API change: `./mvnw test -Dtest=OpenApiDriftTest -Dopenapi.update=true`, commit the diff and
  regenerate the frontend types (`npm run generate:api` in `frontend/`).

Docker image: `docker build -t fulfillment-service .`

## Orders (UC-FULFILLMENT-001, 002)

`/api/v1/fulfillment-orders` is the seller view: create (`Idempotency-Key` required), list and detail. Before an order
is stored, its lines are checked against the read model and inventory-service is asked with the caller's token
(`POST /internal/v1/availability-checks`, `INVENTORY_SERVICE_URL`, timeouts 2 s / 5 s); no transaction is open during
that call. If inventory gives no usable answer, the request is `503` and nothing is stored. Recipient data is personal
data: it goes into no log, event or audit entry (only the country).

## Return-to-seller orders (UC-FULFILLMENT-007)

The service consumes `inventory.QuarantineDispositionDecided.v1` from `inventory.quarantine-lot.events`. A
`RETURN_TO_SELLER` decision creates an `RS-` order that is `READY_FOR_PICKING` at once, with the decision's return
address, one line and the lot (location and units) as its pick list; it publishes `FulfillmentOrderCreated` and
`FulfillmentOrderReadyForPicking` and the audit entry `RETURN_TO_SELLER_ORDER_CREATED`. There is no reservation and no
REST endpoint to create one. A deactivated product is no obstacle. A `DISPOSE` decision is recorded in the inbox and
ignored, and a lot never gets a second order. Picking, packing and shipping work as for standard orders; cancelling
is refused. A product that is not in the read model yet is retried; an unusable payload (incomplete recipient, units
that do not fit, a quantity above 100 000) goes to `inventory.quarantine-lot.events.dlt` without retries.

## Reservation results and retry (UC-FULFILLMENT-004 to 006)

The service consumes `inventory.reservation.events`. `InventoryReserved` sets the warehouse, stores the pick list and
publishes `FulfillmentOrderReadyForPicking`; `InventoryReservationFailed` puts the order `ON_HOLD` and publishes
`FulfillmentOrderPutOnHold`. Only an order in `AWAITING_RESERVATION` changes; a result for any other status is recorded
in the inbox and ignored. What can never be applied (unknown order, wrong seller, unknown enum value, a pick list that
does not fit the lines) goes to `inventory.reservation.events.dlt` without retries.

`POST /api/v1/fulfillment-orders/{orderId}/retry-reservation` with `{"version": n}` repeats the checks of a new order
(active products, availability pre-check) and publishes `FulfillmentOrderReservationRetried` with the next `attempt`.
`Idempotency-Key` is optional.

The result events carry no attempt number. A late result of an earlier attempt is kept out by the inbox: an order is
retried only after that result was applied, and inventory-service answers each attempt once.

## Cancellation (UC-FULFILLMENT-003)

`POST /api/v1/fulfillment-orders/{orderId}/cancel` with `{"version": n, "reason": "..."}` (reason optional) is for the
seller, until picking has started. `POST /api/v1/ops/fulfillment-orders/{orderId}/cancel` with `{"version": n,
"reasonCode": "...", "note": "..."}` is for managers (orders of their warehouses) and admins (all), until the order is
picked. Return-to-seller orders are never cancelled. `FulfillmentOrderCancelled` releases the stock in
inventory-service; the staff-only `note` is not part of it and is kept in the order, the staff view and the audit
details only. `Idempotency-Key` is optional.

## Staff view and start of picking (UC-FULFILLMENT-008, 009)

`GET /api/v1/ops/fulfillment-orders` and `/{orderId}` are for workers and managers (orders of the warehouses in their
token) and admins (all, also orders without a warehouse). The list reads of the recipient only the country; the detail
has the whole recipient, the pick list and, once packed, the parcel. Staff are user IDs only; names are not looked up.

The service consumes `warehouse.TaskStarted.v1` from `warehouse.task.events`. A `PICKING` task of a fulfillment order
moves it from `READY_FOR_PICKING` to `PICKING`, without an event or audit entry. Other tasks, and orders in another
status, are recorded in the inbox and ignored. An unknown order, another seller or warehouse than the order's, or an
unusable payload goes to `warehouse.task.events.dlt` without retries. warehouse-service does not publish the event yet.

## Confirming a pick (UC-FULFILLMENT-010)

`POST /api/v1/ops/fulfillment-orders/{orderId}/pick` (workers and managers of the order's warehouse,
`Idempotency-Key` required) takes `{"version": n, "allocations": [{"allocationId", "quantity", "barcodes"}]}` from
`READY_FOR_PICKING` or `PICKING`. It has to equal the pick list: every allocation exactly once with its quantity and,
for serialized products, exactly its barcodes (compared after trimming, case-sensitive). Otherwise the answer is
`422 PICK_MISMATCH` with one entry of `errors[]` per difference, and nothing is stored. A confirmed pick sets `PICKED`
and writes `FulfillmentOrderPicked`, built from the pick list, and the audit entry `ORDER_PICKED`.

A started picking task changes the version of the order, so a confirmation based on the version before it gets
`409 CONCURRENT_MODIFICATION`; reload the order and confirm again.

## Recording packing (UC-FULFILLMENT-011)

`POST /api/v1/ops/fulfillment-orders/{orderId}/pack` (workers and managers of the order's warehouse, `Idempotency-Key`
optional) takes `{"version": n, "weightGrams", "lengthMm", "widthMm", "heightMm", "attachmentIds"}` from `PICKED`.
Weight is at most 1 000 000 g, each dimension at most 3 000 mm; up to 10 photos, each once. Photos are checked against
the order's seller with the caller's token (`POST /internal/v1/attachment-validations`, `ATTACHMENT_SERVICE_URL`,
timeouts 2 s / 5 s), with no transaction open during the call: `422 INVALID_ATTACHMENT` if one cannot be used, `503` if
the answer is missing or incomplete, and nothing is stored. It sets `PACKED` and writes `FulfillmentOrderPacked` and the
audit entry `ORDER_PACKED`. The seller view shows the photo IDs and the time of packing, not the weight or dimensions.

## Shipping (UC-FULFILLMENT-012)

`POST /api/v1/ops/fulfillment-orders/{orderId}/ship` (workers and managers of the order's warehouse, `Idempotency-Key`
required) takes `{"version": n, "carrier", "trackingNumber"}` from `PACKED`. Both are free text, at most 100
characters after surrounding blanks are removed; a missing or blank tracking number is
`422 TRACKING_NUMBER_REQUIRED`, everything else `422 VALIDATION_FAILED`. It sets `SHIPPED`, which is final, and writes
`FulfillmentOrderShipped` (with all serialized units of the order) and the audit entry `ORDER_SHIPPED`. The seller
view then shows carrier, tracking number and the time of shipping.

## Correcting carrier and tracking number (UC-FULFILLMENT-014)

`POST /api/v1/ops/fulfillment-orders/{orderId}/correct-tracking` (managers of the order's warehouse and admins,
`Idempotency-Key` optional) takes `{"version": n, "carrier", "trackingNumber"}`, with the field rules of shipping, for
a `SHIPPED` `STANDARD` order; anything else is `409 INVALID_STATE_TRANSITION`. Return-to-seller orders are excluded
because inventory-service keeps a copy of their carrier and tracking number on the quarantine lot. The status and the
time and actor of shipping stay. The only thing published is the audit entry `ORDER_TRACKING_CORRECTED` with the old
and new values: no business event, no notification. Values equal to the stored ones write nothing.

## Product read model and backfill (UC-FULFILLMENT-013)

`com.wfp.fulfillment.readmodel` keeps `product_summary` up to date from the `catalog.product.events` of
catalog-service. A row changes only if the snapshot has a higher `version`; rows are never deleted. Errors follow
TL-9: an unusable payload goes straight to `catalog.product.events.dlt`, other errors are tried 3 times first. Order
code is to read it with `ProductSummaryStore.findOwn`, which returns only the seller's own products.

- **On start**, an empty table is filled in the background from catalog's `GET /internal/v1/products`, with the
  service's own client-credentials token (`FULFILLMENT_SERVICE_CLIENT_SECRET`, client `fulfillment-service`, sent in
  the Basic header). Events are consumed at the same time; the newer version wins. If catalog-service does not answer,
  a `WARN` is logged and the service tries again every 30 seconds.
- **By hand**: set `READ_MODEL_BACKFILL=force` and restart. Everything is read again and newer rows stay. Do this
  after the service was stopped for longer than the Kafka retention (7 days), or stopped before the log line
  `Backfill of product_summary finished`, because a partly filled table does not count as empty. Remove the setting
  afterwards.

## Database

`V1__technical_tables.sql` creates the technical tables of ADR-0018 (`outbox_event`, `processed_event`,
`idempotency_record`), `V2__product_summary.sql` the product read model, `V3__fulfillment_orders.sql` orders,
recipients, lines, packing photo IDs and the number sequence, `V4__pick_list.sql` the pick list; no extensions. The app role gets DML on all
tables, including later ones (the data model has no append-only tables).

## Compose profile `fulfillment`

Defined in `infra/docker-compose.yml` (profiles `fulfillment` and `apps`), from the repository root:

```
cp infra/.env.example infra/.env      # once; gitignored
docker compose -f infra/docker-compose.yml --profile fulfillment up -d --build --wait
docker compose -f infra/docker-compose.yml --profile "*" down -v   # without --profile the service container keeps running
```

It builds this folder, starts PostgreSQL, Kafka and Keycloak first (healthy), and publishes port 8086
(`FULFILLMENT_HOST_PORT`). `mem_limit` is 384 MB. Kafka is reached on the internal listener (`kafka:9092`). The token
issuer stays `http://localhost:8180/realms/warehouse` and is validated; only the signing keys are fetched from
`keycloak:8180` inside the compose network. The backfill reaches catalog-service through `CATALOG_SERVICE_URL`
(default: the published host port). In the `apps` profile the gateway reaches the service through
`FULFILLMENT_SERVICE_URL` (default: the published host port).
