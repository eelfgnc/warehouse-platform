# inventory-service

The single source of truth for stock (see `architecture/services/inventory-service.md` and
`architecture/database/inventory-service.md`). So far it has the technical code, the read models of products,
warehouses and locations, the stock model with put away, the internal availability check and location occupancy query, the reservation of
fulfillment orders, the seller views of stock totals and serialized units, and quarantine lots from inspection
rejections with their seller and staff views, low-stock thresholds with their alerts, and stock adjustments
(count correction, lost, found, damaged) with their history.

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
- Generic security and error handling are exercised through the test-only `support/TestController`.
- After an intended API change: `./mvnw test -Dtest=OpenApiDriftTest -Dopenapi.update=true`, commit the diff and
  regenerate the frontend types (`npm run generate:api` in `frontend/`).

Docker image: `docker build -t inventory-service .`

## Read models and backfill (UC-INVENTORY-019)

`com.wfp.inventory.readmodel` keeps `product_summary`, `warehouse_summary` and `location_summary` up to date from the
events of catalog-service and warehouse-service. A row changes only if the snapshot has a higher `version`; rows are
never deleted. A new product (`ProductCreated`, or read by the backfill) also gets its `product_stock` totals row with
zeros. Errors follow TL-9: an unusable payload goes straight to `<topic>.dlt`, other errors are tried 3 times first.

- **On start**, every read-model table that is empty is filled in the background from the owner's `/internal/v1/...`
  endpoint, with the service's own client-credentials token (`INVENTORY_SERVICE_CLIENT_SECRET`, client
  `inventory-service`, sent in the Basic header). Events are consumed at the same time; the newer version wins. If the
  owner does not answer, a `WARN` is logged and the service tries again every 30 seconds. Until then rows can be
  missing, so code that needs one treats that as a retryable error (data model, section 1).
- **By hand**: set `READ_MODEL_BACKFILL=force` and restart. All tables are read again and newer rows stay. Do this
  when the service was stopped before the log line `Backfill of <table> finished`, because a partly filled table does
  not count as empty. Remove the setting afterwards.

## Stock on put away (UC-INVENTORY-013)

`com.wfp.inventory.stock` consumes `inbound.InboundPutAwayRecorded.v1` and adds the goods to the stock item of the
location, to the product total (`product_stock`) and to the ledger (`stock_movement`); SERIALIZED products also get one
`AVAILABLE` unit with history per piece. Code that changes stock first locks the `product_stock` rows of its products in
ascending ID order (`StockRepository.lockProducts`). A location or product missing from the read models is retried, then
dead-lettered; a payload that contradicts them (other warehouse, other seller, existing unit ID or barcode, other
tracking mode than the stock item) is dead-lettered at once.

`InboundShipmentListener` (`com.wfp.inventory.inbound`) is the only listener of the shipment topic: add further
shipment events there.

## Quarantine lots (UC-INVENTORY-012, UC-INVENTORY-005)

`com.wfp.inventory.quarantine` turns every rejected line of `inbound.InboundShipmentInspected.v1` into a lot
(`QL-` number, `AWAITING_DECISION`) at the event's quarantine location, with its reasons, photos and, for SERIALIZED
products, `QUARANTINED` units. Only `product_stock.quarantined` rises (ledger `QUARANTINE_IN`): quarantined goods are in
no stock item, so they cannot be reserved. It publishes `inventory.QuarantineLotCreated.v1` on
`inventory.quarantine-lot.events` and the audit entry `QUARANTINE_LOT_CREATED`. The product need not be in the read model
yet; the quarantine location must be (retried, then dead-lettered). An existing unit ID or barcode or another seller's
product dead-letters the whole event. A line gets one lot, also after a replay.

`GET /api/v1/quarantine-lots[/{lotId}]` is the seller view (`SELLER`, `ADMIN`), without warehouse, location or staff
data; `GET /api/v1/ops/quarantine-lots[/{lotId}]` is the staff view, limited to the caller's `warehouse_ids`.
Lots also come from `DAMAGED` adjustments (below) and behave the same. A returned lot is closed by its return-to-seller
order (see picking, packing and shipping).

`POST /api/v1/quarantine-lots/{lotId}/decide` (UC-INVENTORY-006, `SELLER`, `Idempotency-Key` required) records the
seller's final decision: `DISPOSE` sets `DISPOSAL_REQUESTED`, `RETURN_TO_SELLER` with a complete recipient sets
`RETURN_REQUESTED`. The lot row is locked, so there is one decision per lot. It publishes
`inventory.QuarantineDispositionDecided.v1` and the audit entry `QUARANTINE_DECISION_MADE`; counters and units do not
change. The recipient is personal data: it is in the lot, the event and (24 hours) the idempotency record, never in logs
or audit details.

`POST /api/v1/ops/quarantine-lots/{lotId}/record-disposal` (UC-INVENTORY-007, `WAREHOUSE_WORKER`, `WAREHOUSE_MANAGER`,
`Idempotency-Key` required) disposes of a whole `DISPOSAL_REQUESTED` lot: the lot becomes `DISPOSED`, its units become
`DISPOSED` without a location, `product_stock.quarantined` falls (ledger `QUARANTINE_DISPOSED`), and
`inventory.QuarantineLotDisposed.v1` and the audit entry `QUARANTINE_DISPOSED` are written. It locks the product's
`product_stock` row, then the lot. `available` does not change, so there is no low stock alert. The optional `note` is
staff-only: it is in the lot, the staff view and (24 hours) the idempotency record, never in events, audit details,
seller views or logs. A deactivated warehouse does not block a disposal.

## Availability check (UC-INVENTORY-011)

`POST /internal/v1/availability-checks` (`com.wfp.inventory.availability`) answers whether one warehouse can ship all
lines of an order. It takes the forwarded `SELLER` token, or `ADMIN` / `SERVICE` with `sellerId` in the body. Only
`available` stock in active `STORAGE` locations of active warehouses counts. It reads without locks and writes nothing,
so a later reservation can still fail. The answer names products and totals, never warehouses (TL-32).

## Location occupancy (UC-INVENTORY-020)

`GET /internal/v1/locations/{locationId}/occupancy` (`com.wfp.inventory.occupancy`) tells warehouse-service whether a
location holds stock before it deactivates it or changes its type. It takes the forwarded `WAREHOUSE_MANAGER` token
(only locations of its `warehouse_ids`, else `404`), `ADMIN` or `SERVICE`. It counts stock items with `onHand > 0`,
units located there, and quarantine lots whose goods are still there (`AWAITING_DECISION`, `DISPOSAL_REQUESTED`,
`RETURN_REQUESTED` not yet picked). A location missing from the read model is simply not occupied. It reads without
locks and writes nothing.

## Reservation (UC-INVENTORY-014)

`com.wfp.inventory.reservation` consumes `fulfillment.FulfillmentOrderCreated.v1` (`STANDARD` only) and
`fulfillment.FulfillmentOrderReservationRetried.v1`. The whole order is reserved from one warehouse (recipient country,
then most stock, then warehouse code) and from as few locations as possible, with exact units for SERIALIZED products.
It publishes `inventory.InventoryReserved.v1` or `inventory.InventoryReservationFailed.v1` on
`inventory.reservation.events`, with the audit entry, in the same transaction. Candidates and shortages come from the
same query and rule as the availability check (`ShortageRule`). Locks: `product_stock` by product ID, then stock items
by ID, then units by ID. An order is reserved once; every attempt is kept in `reservation_attempt`.
`ReservationListener` is the only listener of the order topic: add further order events there.

## Release on cancellation (UC-INVENTORY-015)

`fulfillment.FulfillmentOrderCancelled.v1` releases the `ACTIVE` reservation of the order: counters and units go back to
available, the reservation is `RELEASED`, and `inventory.InventoryReservationReleased.v1` and the audit entry are
written in the same transaction, with the same lock order. A released reservation is a no-op; a `CONSUMED` reservation
dead-letters the event. An order without a reservation is remembered in `order_cancellation`, and the reservation skips
it, so a late or replayed created or retry event never reserves it. Both sides first take an advisory lock on the order
ID, so they cannot miss each other. The rows are never deleted.

## Picking, packing and shipping (UC-INVENTORY-016, UC-INVENTORY-017)

`fulfillment.FulfillmentOrderPicked.v1` of a standard order consumes the `ACTIVE` reservation: `onHand` and `reserved`
fall at the allocated locations and in the product total (`available` stays), units become `PICKED` and lose their
location, the ledger gets `PICK` rows and the reservation is `CONSUMED`. `picked[]` must equal the allocations.
`FulfillmentOrderPacked` moves the listed units `PICKED -> PACKED`, `FulfillmentOrderShipped` `PACKED -> SHIPPED`; all
listed units or none. Nothing is published or audited for a standard order.

A return-to-seller order takes the goods of its lot (`quarantineLotId`, `com.wfp.inventory.quarantine`), with the
`product_stock` row and then the lot locked. Picking sets the lot's `return_order_id` and `return_picked_at` and moves its
units `QUARANTINED -> PICKED` without a location, so the location is no longer occupied; the lot stays
`RETURN_REQUESTED` and in the `quarantined` total. `picked[]` must be exactly the lot. Packing moves the units like any
order. Shipping turns them `RETURNED_TO_SELLER`, sets the lot `RETURNED` with carrier and tracking number, lowers
`quarantined` (ledger `QUARANTINE_RETURNED`, source the order) and writes `inventory.QuarantineLotReturned.v1` and the
audit entry `QUARANTINE_RETURNED`. A return order whose goods are missing or damaged stays open here (#357).

A pick without an `ACTIVE` reservation or a lot waiting for its return, a pick that differs from it, a second pick, a
shipment of a lot its order did not pick and a unit of another order or in another status go to the dead-letter topic
without retries. After the cause is fixed they can be replayed from there, in their order per fulfillment order.

## Seller views (UC-INVENTORY-001, UC-INVENTORY-002)

`GET /api/v1/stock-summaries[/{productId}]` (`com.wfp.inventory.stocksummary`) and
`GET /api/v1/inventory-units[/{unitId}]` (`com.wfp.inventory.unit`) are for `SELLER` and `ADMIN`; no warehouse,
location, reservation or actor column is read into them. A summary starts at the product read model, so a product
without stock has zeros and stock of a product whose details have not arrived is not listed yet. A unit of such a
product is listed without `sku`. Staff moves are left out of a unit's history.

## Low stock (UC-INVENTORY-004, UC-INVENTORY-018)

`com.wfp.inventory.lowstock`. `GET /api/v1/low-stock-thresholds` (`SELLER`, `ADMIN`) and
`PUT`/`DELETE /api/v1/low-stock-thresholds/{productId}` (`SELLER`; inactive products too). A threshold is compared with
`product_stock.available`, the seller's total over all warehouses: below it the state is `LOW`, at or above it `OK`.
Only a change of the state publishes `inventory.LowStockDetected.v1` or `inventory.LowStockResolved.v1` on
`inventory.stock.events` (no warehouse data), in the transaction that caused it; removing a `LOW` threshold publishes
the latter without `threshold`. Threshold changes are audited (`LOW_STOCK_THRESHOLD_CHANGED`), alerts are not. The
stock summaries show `threshold` and `lowStock` from the same rows.

**New stock writers** (for example moves #153) need nothing: call `StockRepository.lockProducts` first, as every
writer must, and change `product_stock` in that transaction. The lock publishes `ProductStockLocked`, and
`LowStockDetector` evaluates those products just before the commit, so the net result of the transaction counts and a
move, which leaves the total alone, raises nothing.

**Lock order:** threshold rows come after all stock rows and are only locked or written under the `product_stock` lock
of their product. That lock is what makes it one event per crossing, and the threshold rows cannot add a deadlock.

## Stock adjustments (UC-INVENTORY-008, UC-INVENTORY-010, UC-INVENTORY-001)

`com.wfp.inventory.adjustment`. `POST /api/v1/stock-adjustments` (`WAREHOUSE_MANAGER`, `Idempotency-Key` required)
records `COUNT_CORRECTION` (QUANTITY only), `LOST` or `FOUND`, by signed quantity or, for SERIALIZED products, by unit
barcodes; a quantity of 1 to 100 000, or 1 to 2 000 barcodes (so that the event stays below Kafka's 1 MB). The location must be an active `STORAGE` location of the caller's warehouses; inactive
products and warehouses can be adjusted. A decrease takes only unreserved stock. `LOST` takes `AVAILABLE` units of the
location, `FOUND` takes `LOST` units of the same warehouse. An increase at a location without stock creates the stock
item. It publishes `inventory.StockAdjusted.v1` on `inventory.stock.events` and the audit entry `STOCK_ADJUSTED`.

The `note` is staff-only: not in events, audit details, seller views or logs. The `sellerNote` is in the event only.

**Lock order:** the product's `product_stock` row, the stock item, the units by ID, then lot and threshold rows.

`GET /api/v1/stock-adjustments[/{adjustmentId}]` is the staff view (`WAREHOUSE_MANAGER` limited to `warehouse_ids`,
`ADMIN`). `GET /api/v1/stock-summaries/{productId}/adjustments` (`SELLER`, `ADMIN`) is the seller's history: delta,
reason and time.

### Damaged goods (UC-INVENTORY-009)

`DAMAGED` additionally takes `damageReasonCode` (required), `quarantineLocationId` (required: an active `QUARANTINE`
location in the warehouse of `locationId`, which stays an active `STORAGE` location) and up to 10 `attachmentIds`. The
goods leave the stock item and go into a new lot with source `ADJUSTMENT` at the quarantine location: `on_hand` falls,
`product_stock.quarantined` rises (ledger `ADJUSTMENT` and `QUARANTINE_IN`), units become `QUARANTINED` there, and both
`StockAdjusted` and `QuarantineLotCreated` are published with their audit entries. The `sellerNote` (required for the
damage reason `OTHER`) is the lot's reason note. `quarantine.DamagedLotService` creates the lot with the code of the
inspection lots. The lot is inserted before the adjustment (its foreign key is deferred).

**Photos** are checked with attachment-service (`POST /internal/v1/attachment-validations`, the caller's token,
`ATTACHMENT_SERVICE_URL`) after the idempotency key is claimed and before the transaction, so no lock waits for it and
a replay does not ask again (`IdempotencyService.executeAfter`). A bad ID is `422 INVALID_ATTACHMENT`, no usable answer
`503`. Without `attachmentIds` it is not called.

## Staff views (UC-INVENTORY-003)

`GET /api/v1/stock-items` (`com.wfp.inventory.stockitem`) lists stock per product and location, and
`GET /api/v1/ops/inventory-units[/{unitId}]` (`com.wfp.inventory.unit`) serialized units with their location; the unit
detail has the full history including moves, causes and acting staff users. Both are for `WAREHOUSE_WORKER`,
`WAREHOUSE_MANAGER` (limited to `warehouse_ids`) and `ADMIN`. Empty stock items are listed only with
`includeEmpty=true`. A product or location that the read model does not know yet has no `sku` or `locationCode`.

## Stock moves (UC-INVENTORY-021)

`POST /api/v1/stock-moves` and `GET /api/v1/stock-moves[/{moveId}]` (`com.wfp.inventory.move`) are for warehouse staff
of the warehouse and for `ADMIN`. A move takes only `available` stock or `AVAILABLE` units (at most 100 000 pieces, or
100 barcodes) to another active `STORAGE` location of the same warehouse. It writes `stock_move`, one ledger row per
side (`MOVE_OUT`, `MOVE_IN`), unit history with cause `MOVE` and the audit entry `STOCK_MOVED`. Product totals stay, so
there is no business event and no low-stock evaluation, and sellers see nothing of it.

Locks: the `product_stock` row of the product, then **both stock items in one statement in ascending stock item ID**
(not source before target), then the units in ascending ID. Because every writer of a product's stock takes the product
row first, opposite moves and a move next to a reservation run one after the other. A missing target stock item is
created under that lock.

## Database

`V1__technical_tables.sql` creates `pg_trgm` and the technical tables of ADR-0018 (`outbox_event`, `processed_event`,
`idempotency_record`), `V2__read_models.sql` the three read models and `product_stock`,
`V3__stock.sql` `stock_item`, `inventory_unit`, `inventory_unit_history` and `stock_movement`, `V4__reservations.sql`
`reservation`, its lines, allocations and allocated units, and `reservation_attempt`, `V5__order_cancellations.sql`
`order_cancellation`, `V6__low_stock_thresholds.sql` `low_stock_threshold`, `V7__quarantine_lots.sql` `quarantine_lot`,
its reasons and attachments and the sequence of the lot numbers. `V8__inventory_unit_product_index.sql` indexes units by product,
`V9__stock_adjustments.sql` `stock_adjustment`, `stock_adjustment_unit` and the lot's foreign key to its adjustment,
`V10__stock_moves.sql` `stock_move` and `stock_move_unit`. The app role gets DML on
all tables, including later ones: a migration that adds an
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

The profile sets the backfill variables (`INVENTORY_SERVICE_CLIENT_SECRET`, `KEYCLOAK_TOKEN_URI`,
`CATALOG_SERVICE_URL`, `WAREHOUSE_SERVICE_URL`). `ATTACHMENT_SERVICE_URL`, needed for a `DAMAGED` adjustment with
photos, is added to it in a separate change.
