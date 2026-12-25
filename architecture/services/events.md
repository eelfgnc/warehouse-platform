# Event Catalog

Contracts of all Kafka events (ADR-0005, ADR-0006). Each event is owned by its producing service. Payload fields are listed by name and meaning. Exact JSON Schemas follow during implementation, and types per api-conventions section 8 apply (UUID strings, ISO-8601 instants ending in `At`, integer quantities, SI units in field names).

## Conventions

- **Envelope:** CloudEvents 1.0 structured JSON (ADR-0006):
  - `id`: unique per event, used for deduplication;
  - `source`: `/<service>`;
  - `type`: `<domain>.<EventName>.v1`;
  - `subject`: aggregate ID;
  - `time`;
  - `sellerid`: extension, set when the data is seller-owned;
  - `traceparent`;
  - `data`: the payload.
- **Topic and key:** one topic per producing service and aggregate type, `<domain>.<aggregate>.events`. Message key = aggregate ID (per-aggregate ordering), unless stated otherwise.
- **Message size:** a message may be up to **10 MB** (10 485 760 bytes), for every topic including `<topic>.dlt` (issue #275). The same value is set in two places only: the broker default `message.max.bytes` with `replica.fetch.max.bytes` (`infra/docker-compose.yml`; no topic overrides it) and `max.request.size` of every service's producer, which also publishes its dead letters. Consumers keep Kafka's defaults: a fetch always returns at least one record, however large. The largest events are `InboundShipmentInspected` (about 8 MB) and `InboundPutAwayRecorded` (below 5 MB); the inbound limits of TL-12a keep them below the maximum, except for shipments received before those limits.
- **Event-carried state:** payloads contain what consumers need to act and to keep read models, so consumers never call back.
- **Versioning:** additive changes only within `v1`; consumers ignore unknown fields and event types they do not handle. An **unknown enum value** in a field the consumer maps to an enum is not ignored: the event goes to the dead-letter topic without retry (TL-9). When an enum gets a new value, deploy the consumers that read it before the producer sends it.
- **Warehouse data** may appear in events (service-to-service, ADR-0017 C6). Consumers that show data to sellers must not expose it.
- **Personal data:** recipient data appears only in `QuarantineDispositionDecided` (the seller's own return address). Order events carry the recipient country only.
- Common value objects:
  - `Address` = `line1`, `line2`, `city`, `postalCode`, `region`, `country` (ISO 3166-1 alpha-2).
  - `ProductSnapshot` (the product fields consumers need, not the full product; e.g. no `description`) = `productId`, `sellerId`, `sku`, `name`, `barcode` (optional), `trackingMode`, `active`, `trackingModeLocked`, `weightGrams`, `lengthMm`, `widthMm`, `heightMm`, `version`.
  - `Unit` = `unitId`, `barcode`, `manufacturerSerial` (optional).
- **IDs, numbers and actors (ADR-0018):**
  - All IDs are UUIDv7.
  - Business numbers use the prefixes `IN-` (inbound shipment), `FO-` (fulfillment order), `RS-` (return-to-seller order), `QL-` (quarantine lot) and `IU` (inventory unit barcode).
  - Actions without a human actor use the actor `system:<service>` with role `SYSTEM`. All `...ByUserId` fields carry this value for system actions.

### Rejection reason codes (single definition)

Used by inbound-service (inspection rejections), inventory-service (quarantine lots, `DAMAGED` adjustments) and their events:

| Code | Meaning |
|---|---|
| `DAMAGED` | Physically damaged |
| `DEFECTIVE` | Does not work / manufacturing defect |
| `WRONG_ITEM` | Not the announced product |
| `EXPIRED` | Past its expiry date |
| `MISSING_PARTS` | Incomplete |
| `NOT_LABELED` | Missing or unreadable labels |
| `OTHER` | Anything else; a `note` is **required** |

## Overview

| Type | Topic | Producer | Consumers |
|---|---|---|---|
| `seller.SellerApplicationSubmitted.v1` | `seller.seller-application.events` | seller | activity |
| `seller.SellerApplicationApproved.v1` | `seller.seller-application.events` | seller | activity |
| `seller.SellerApplicationRejected.v1` | `seller.seller-application.events` | seller | activity |
| `catalog.ProductCreated.v1` | `catalog.product.events` | catalog | inbound, inventory, fulfillment |
| `catalog.ProductUpdated.v1` | `catalog.product.events` | catalog | inbound, inventory, fulfillment |
| `catalog.ProductDeactivated.v1` | `catalog.product.events` | catalog | inbound, inventory, fulfillment |
| `catalog.ProductReactivated.v1` | `catalog.product.events` | catalog | inbound, inventory, fulfillment |
| `warehouse.WarehouseCreated.v1` | `warehouse.warehouse.events` | warehouse | inbound, inventory |
| `warehouse.WarehouseUpdated.v1` | `warehouse.warehouse.events` | warehouse | inbound, inventory |
| `warehouse.WarehouseDeactivated.v1` | `warehouse.warehouse.events` | warehouse | inbound, inventory |
| `warehouse.LocationCreated.v1` | `warehouse.location.events` | warehouse | inbound, inventory |
| `warehouse.LocationUpdated.v1` | `warehouse.location.events` | warehouse | inbound, inventory |
| `warehouse.LocationDeactivated.v1` | `warehouse.location.events` | warehouse | inbound, inventory |
| `warehouse.TaskCreated.v1` | `warehouse.task.events` | warehouse | activity (assignee if set, managers if `UNASSIGNED`) |
| `warehouse.TaskAssigned.v1` | `warehouse.task.events` | warehouse | activity |
| `warehouse.TaskUnassigned.v1` | `warehouse.task.events` | warehouse | activity |
| `warehouse.TaskStarted.v1` | `warehouse.task.events` | warehouse | fulfillment |
| `warehouse.TaskCompleted.v1` | `warehouse.task.events` | warehouse | none in v1 (later billing) |
| `warehouse.TaskCancelled.v1` | `warehouse.task.events` | warehouse | none in v1 |
| `inbound.InboundShipmentSubmitted.v1` | `inbound.inbound-shipment.events` | inbound | warehouse, catalog |
| `inbound.InboundShipmentCancelled.v1` | `inbound.inbound-shipment.events` | inbound | warehouse |
| `inbound.InboundShipmentReceived.v1` | `inbound.inbound-shipment.events` | inbound | warehouse, activity |
| `inbound.InboundShipmentInspected.v1` | `inbound.inbound-shipment.events` | inbound | warehouse, inventory, attachment |
| `inbound.InboundPutAwayRecorded.v1` | `inbound.inbound-shipment.events` | inbound | inventory |
| `inbound.InboundShipmentCompleted.v1` | `inbound.inbound-shipment.events` | inbound | warehouse, activity |
| `inventory.InventoryReserved.v1` | `inventory.reservation.events` | inventory | fulfillment |
| `inventory.InventoryReservationFailed.v1` | `inventory.reservation.events` | inventory | fulfillment |
| `inventory.InventoryReservationReleased.v1` | `inventory.reservation.events` | inventory | none in v1 |
| `inventory.StockAdjusted.v1` | `inventory.stock.events` | inventory | activity |
| `inventory.LowStockDetected.v1` | `inventory.stock.events` | inventory | activity |
| `inventory.LowStockResolved.v1` | `inventory.stock.events` | inventory | none in v1 |
| `inventory.QuarantineLotCreated.v1` | `inventory.quarantine-lot.events` | inventory | activity, attachment |
| `inventory.QuarantineDispositionDecided.v1` | `inventory.quarantine-lot.events` | inventory | warehouse, fulfillment, activity |
| `inventory.QuarantineLotDisposed.v1` | `inventory.quarantine-lot.events` | inventory | warehouse, activity |
| `inventory.QuarantineLotReturned.v1` | `inventory.quarantine-lot.events` | inventory | none in v1 |
| `fulfillment.FulfillmentOrderCreated.v1` | `fulfillment.fulfillment-order.events` | fulfillment | inventory |
| `fulfillment.FulfillmentOrderReservationRetried.v1` | `fulfillment.fulfillment-order.events` | fulfillment | inventory |
| `fulfillment.FulfillmentOrderPutOnHold.v1` | `fulfillment.fulfillment-order.events` | fulfillment | activity |
| `fulfillment.FulfillmentOrderReadyForPicking.v1` | `fulfillment.fulfillment-order.events` | fulfillment | warehouse |
| `fulfillment.FulfillmentOrderPicked.v1` | `fulfillment.fulfillment-order.events` | fulfillment | inventory, warehouse |
| `fulfillment.FulfillmentOrderPacked.v1` | `fulfillment.fulfillment-order.events` | fulfillment | inventory, warehouse, attachment |
| `fulfillment.FulfillmentOrderShipped.v1` | `fulfillment.fulfillment-order.events` | fulfillment | inventory, activity |
| `fulfillment.FulfillmentOrderCancelled.v1` | `fulfillment.fulfillment-order.events` | fulfillment | inventory, warehouse |
| `audit.AuditRecorded.v1` | `audit.events` | all services | activity |

Events with "none in v1" consumers are published because they complete the aggregate's history and are cheap with the outbox. Later consumers (billing, analytics) can use them within the retention period.

---

## seller-service

Topic `seller.seller-application.events`, key `applicationId`. No `sellerid` extension before approval.

### `seller.SellerApplicationSubmitted.v1`
- **When:** an applicant submits an application.
- **Payload:** `applicationId`, `applicantUserId` (Keycloak `sub`), `companyName`, `country`, `submittedAt`.

### `seller.SellerApplicationApproved.v1`
- **When:** an Admin approves (committed together with the Seller record and the Keycloak sync job).
- **Payload:** `applicationId`, `applicantUserId`, `sellerId`, `companyName`, `approvedByUserId`, `approvedAt`.

### `seller.SellerApplicationRejected.v1`
- **When:** an Admin rejects.
- **Payload:** `applicationId`, `applicantUserId`, `reason`, `rejectedByUserId`, `rejectedAt`.

---

## catalog-service

Topic `catalog.product.events`, key `productId`, `sellerid` set.

| Type | When | Payload |
|---|---|---|
| `catalog.ProductCreated.v1` | Product created | `ProductSnapshot`, `occurredAt` |
| `catalog.ProductUpdated.v1` | Fields changed or tracking mode locked | `ProductSnapshot`, `changedFields` (names), `occurredAt` |
| `catalog.ProductDeactivated.v1` | Deactivated | `ProductSnapshot` (`active=false`), `occurredAt` |
| `catalog.ProductReactivated.v1` | Reactivated | `ProductSnapshot` (`active=true`), `occurredAt` |

Consumers keep the latest snapshot by `version`, ignoring older ones.

---

## warehouse-service

### Warehouses: topic `warehouse.warehouse.events`, key `warehouseId`

| Type | When | Payload |
|---|---|---|
| `warehouse.WarehouseCreated.v1` | Created | `warehouseId`, `code`, `name`, `address` (`Address`), `timeZone`, `defaultForInbound`, `active`, `version`, `occurredAt` |
| `warehouse.WarehouseUpdated.v1` | Any change incl. default-for-inbound flag and reactivation | same snapshot |
| `warehouse.WarehouseDeactivated.v1` | Deactivated | same snapshot (`active=false`) |

When the default-for-inbound flag moves, two `WarehouseUpdated` events are published (old and new default) in the same transaction.

### Locations: topic `warehouse.location.events`, key `locationId`

| Type | When | Payload |
|---|---|---|
| `warehouse.LocationCreated.v1` | Created | `locationId`, `warehouseId`, `code`, `type` (`RECEIVING`, `STORAGE`, `QUARANTINE`, `PACKING`, `SHIPPING`), `active`, `version`, `occurredAt` |
| `warehouse.LocationUpdated.v1` | Code/type changed or reactivated | same snapshot |
| `warehouse.LocationDeactivated.v1` | Deactivated | same snapshot (`active=false`) |

### Tasks: topic `warehouse.task.events`, key `taskId`, `sellerid` set

Common task fields:
- `taskId`, `taskType` (`RECEIVING`, `INSPECTION`, `PUT_AWAY`, `PICKING`, `PACKING`, `DISPOSAL`), `warehouseId`, `sellerId`;
- `sourceType` (`INBOUND_SHIPMENT`, `FULFILLMENT_ORDER`, `QUARANTINE_LOT`), `sourceId`, `sourceNumber`;
- `status`, `assigneeStaffMemberId` (optional), `assigneeUserId` (optional, Keycloak `sub`).

| Type | When | Additional payload |
|---|---|---|
| `warehouse.TaskCreated.v1` | Task created from a domain event (already includes the automatic assignment if a worker was found; otherwise `status=UNASSIGNED`) | `createdAt` |
| `warehouse.TaskAssigned.v1` | Assignment changed after creation: manual, start-of-day, absence, deactivation, or a retry of an `UNASSIGNED` task after reactivation, membership added or absence removed | `previousAssigneeUserId` (optional), `assignedByUserId` (`system:warehouse-service` for automatic), `reason` (`MANUAL`, `START_OF_DAY`, `ABSENCE`, `ASSIGNEE_DEACTIVATED`, `MEMBERSHIP_CHANGED`, `WORKER_AVAILABLE`), `assignedAt`. `status` stays `IN_PROGRESS` when a started task is reassigned manually |
| `warehouse.TaskUnassigned.v1` | Task lost its assignee and no worker is available | `previousAssigneeUserId`, `reason` (`NO_AVAILABLE_WORKER`), `occurredAt` |
| `warehouse.TaskStarted.v1` | Assignee starts the task | `startedByUserId`, `startedAt` |
| `warehouse.TaskCompleted.v1` | Result event received | `completedByUserId` (from the result event), `completedAt` |
| `warehouse.TaskCancelled.v1` | Source cancelled | `reason`, `cancelledAt` |

---

## inbound-service

Topic `inbound.inbound-shipment.events`, key `shipmentId`, `sellerid` set. Common fields: `shipmentId`, `shipmentNumber`, `sellerId`, `warehouseId`.

### `inbound.InboundShipmentSubmitted.v1`
- **When:** the seller submits the shipment.
- **Payload:** common fields, `expectedArrivalDate`, `lines[]` (`lineId`, `productId`, `sku`, `trackingMode`, `expectedQuantity`), `packageCount`, `packages[]` (`packageId`, `carrier`, `trackingNumber`, both optional), `submittedAt`.

### `inbound.InboundShipmentCancelled.v1`
- **When:** cancelled by the seller (draft/submitted) or a manager (submitted).
- **Payload:** common fields, `previousStatus`, `reason` (optional; seller's own text, seller cancellations only), `reasonCode` (staff cancellations only: `NOT_ARRIVED`, `SELLER_REQUEST`, `DAMAGED_IN_TRANSIT`, `OTHER`; phase-4 decision TL-33), `cancelledByUserId`, `cancelledAt`. The staff-only cancellation note is never published.

### `inbound.InboundShipmentReceived.v1`
- **When:** receipt recorded.
- **Payload:** common fields, `lines[]` (`lineId`, `productId`, `sku`, `expectedQuantity`, `receivedQuantity`), `hasDiscrepancy`, `packagesReceivedCount`, `packageFlags[]` (`packageId`, `flags[]`, e.g. `NOT_ARRIVED`, `DAMAGED_PACKAGING`; optional), `receivedByUserId`, `receivedAt`.
- **Note:** `hasDiscrepancy` is true only if a line's received quantity differs from the expected quantity. Package count and package flags are informational.

### `inbound.InboundShipmentInspected.v1`
- **When:** inspection recorded.
- **Payload:**
  - common fields;
  - `lines[]`, each with:
    - `lineId`, `productId`, `sku`, `trackingMode`;
    - `acceptedQuantity`, `rejectedQuantity`;
    - `acceptedUnits[]` (`Unit`), `rejectedUnits[]` (`Unit` + optional `reasonCode`);
    - `rejections[]` (`reasonCode`, `quantity`, `note`; codes from [Rejection reason codes](#rejection-reason-codes-single-definition), `note` required for `OTHER`);
    - `attachmentIds[]`;
  - `quarantineLocationId` (if anything was rejected), `inspectedByUserId`, `inspectedAt`.
- **Note:** units are present only for SERIALIZED products; their `unitId` and `barcode` are generated here and adopted by inventory.

### `inbound.InboundPutAwayRecorded.v1`
- **When:** each (partial) put away.
- **Payload:** common fields, `putAwayId`, `items[]` (`productId`, `trackingMode`, `locationId`, `quantity`, `units[]` (`Unit`)), `recordedByUserId`, `recordedAt`.

### `inbound.InboundShipmentCompleted.v1`
- **When:** all accepted items are put away, or the inspection accepted nothing.
- **Payload:** common fields, `lines[]` (`productId`, `sku`, `expectedQuantity`, `receivedQuantity`, `acceptedQuantity`, `rejectedQuantity`, `putAwayQuantity`), `completedByUserId` (optional: actor of the last put away; absent if the inspection accepted nothing), `completedAt`.

---

## inventory-service

### Reservations: topic `inventory.reservation.events`, key `fulfillmentOrderId`, `sellerid` set

### `inventory.InventoryReserved.v1`
- **When:** a reservation succeeded for a standard order (on `FulfillmentOrderCreated` or `FulfillmentOrderReservationRetried`).
- **Payload:** `reservationId`, `fulfillmentOrderId`, `sellerId`, `warehouseId`, `allocations[]` (`productId`, `sku`, `locationId`, `locationCode`, `quantity`, `units[]` (`Unit`)), `reservedAt`.

### `inventory.InventoryReservationFailed.v1`
- **When:** no single warehouse can supply all lines at reservation time.
- **Payload:** `fulfillmentOrderId`, `sellerId`, `reason` (`INSUFFICIENT_STOCK`, `PRODUCT_INACTIVE`; `PRODUCT_INACTIVE` if any shortage entry has it), `shortages[]` (non-empty; one entry per short product: `productId`, `requested`, `availableTotal` (the seller's reservable available stock summed over **all** warehouses; no warehouse IDs), `reason`: `INSUFFICIENT_STOCK` (total < requested), `NOT_IN_SINGLE_WAREHOUSE` (total enough but no single warehouse can ship all lines; then every line's product is listed), `PRODUCT_INACTIVE`), `failedAt`. Reservation is single-warehouse per order (phase-4 decision TL-32).
- **Note:** contains no warehouse data, so it can feed seller-facing messages directly.

### `inventory.InventoryReservationReleased.v1`
- **When:** an active reservation is released (order cancelled).
- **Payload:** `reservationId`, `fulfillmentOrderId`, `sellerId`, `warehouseId`, `reason` (`ORDER_CANCELLED`), `releasedAt`.

### Stock: topic `inventory.stock.events`, key `productId`, `sellerid` set

### `inventory.StockAdjusted.v1`
- **When:** a manager records an adjustment.
- **Payload:**
  - `adjustmentId`, `sellerId`, `productId`, `sku`, `warehouseId`, `locationId`, `quantityDelta`, `units[]` (`Unit`);
  - `reasonCode` (`COUNT_CORRECTION`, `LOST`, `FOUND`, `DAMAGED`) and, for `DAMAGED`, a `damageReasonCode` from the rejection reason codes;
  - `sellerNote` (optional, max 500; the note written for the seller), `attachmentIds[]` (`DAMAGED` only), `quarantineLotId` (`DAMAGED` only). The manager's staff-only `note` is **not** carried in the event (phase-4 decision PO-1);
  - `adjustedByUserId`, `adjustedAt`.
- **Note:** `COUNT_CORRECTION` is used for QUANTITY products only. SERIALIZED products use `LOST`/`FOUND` with barcodes.

### `inventory.LowStockDetected.v1`
- **When:** the seller's total available stock of a product falls below its threshold (crossing only). Setting or raising a threshold above the current total also fires it immediately.
- **Payload:** `sellerId`, `productId`, `sku`, `totalAvailable`, `threshold`, `detectedAt`. No warehouse data.

### `inventory.LowStockResolved.v1`
- **When:** the total is back at or above the threshold, or the threshold was removed or lowered.
- **Payload:** `sellerId`, `productId`, `sku`, `totalAvailable`, `threshold` (optional), `resolvedAt`.

### Quarantine lots: topic `inventory.quarantine-lot.events`, key `lotId`, `sellerid` set

Common lot fields:
- `lotId`, `lotNumber` (`QL-`), `sellerId`, `warehouseId`, `locationId`, `locationCode`;
- `productId`, `sku`, `trackingMode`, `quantity`, `units[]` (`Unit` + optional `reasonCode`);
- `sourceType` (`INSPECTION`, `ADJUSTMENT`), `sourceShipmentId` and `sourceShipmentNumber` (inspection only), `sourceAdjustmentId` (adjustment only).

### `inventory.QuarantineLotCreated.v1`
- **When:** a lot is created from rejected inspection items or a `DAMAGED` adjustment.
- **Payload:** common fields, `reasons[]` (`reasonCode` from the rejection reason codes, `quantity`, `note`), `attachmentIds[]`, `createdAt`.
- **Consumers:** activity (seller notification and 14-day reminder) and attachment (links `attachmentIds` with reference type `QUARANTINE_LOT`; relevant for `DAMAGED` adjustment photos).

### `inventory.QuarantineDispositionDecided.v1`
- **When:** the seller decides.
- **Payload:** common fields, `decision` (`DISPOSE`, `RETURN_TO_SELLER`), `returnRecipient` (only for `RETURN_TO_SELLER`; all fields **required**: `name`, `phone`, `email`, `address` (`Address`), matching the mandatory recipient fields of fulfillment orders), `decidedByUserId`, `decidedAt`.

### `inventory.QuarantineLotDisposed.v1`
- **When:** staff record the disposal.
- **Payload:** common fields, `disposedByUserId`, `disposedAt`.

### `inventory.QuarantineLotReturned.v1`
- **When:** the return-to-seller order has shipped.
- **Payload:** common fields, `returnOrderId`, `carrier`, `trackingNumber`, `returnedAt`.

---

## fulfillment-service

Topic `fulfillment.fulfillment-order.events`, key `orderId`, `sellerid` set. Common fields: `orderId`, `orderNumber`, `sellerId`, `orderType` (`STANDARD`, `RETURN_TO_SELLER`), `quarantineLotId` (return only), `warehouseId` (once known).

### `fulfillment.FulfillmentOrderCreated.v1`
- **When:** order created (seller order, or return order from a quarantine decision).
- **Payload:** common fields, `externalOrderReference`, `salesChannel`, `lines[]` (`lineId`, `productId`, `sku`, `trackingMode`, `quantity`), `recipientCountry`, `createdAt`.

### `fulfillment.FulfillmentOrderReservationRetried.v1`
- **When:** retry of an `ON_HOLD` order.
- **Payload:** same fields as `FulfillmentOrderCreated`, plus `attempt`, `retriedByUserId`, `retriedAt`.

### `fulfillment.FulfillmentOrderPutOnHold.v1`
- **When:** `InventoryReservationFailed` processed.
- **Payload:** common fields, `reason`, `shortages[]` (`productId`, `sku`, `requested`, `availableTotal`, `reason`; copied from `InventoryReservationFailed`), `heldAt`.

### `fulfillment.FulfillmentOrderReadyForPicking.v1`
- **When:** reservation confirmed (standard) or return order created.
- **Payload:** common fields (`warehouseId` set), `pickList[]` (`productId`, `sku`, `locationId`, `locationCode`, `quantity`, `units[]` (`Unit`)), `readyAt`.

### `fulfillment.FulfillmentOrderPicked.v1`
- **When:** pick confirmed.
- **Payload:** common fields, `picked[]` (`productId`, `locationId`, `quantity`, `unitIds[]`), `pickedByUserId`, `pickedAt`.

### `fulfillment.FulfillmentOrderPacked.v1`
- **When:** packing recorded.
- **Payload:** common fields, `unitIds[]`, `parcel` (`weightGrams`, `lengthMm`, `widthMm`, `heightMm`), `attachmentIds[]`, `packedByUserId`, `packedAt`.

### `fulfillment.FulfillmentOrderShipped.v1`
- **When:** carrier and tracking number recorded.
- **Payload:** common fields, `carrier`, `trackingNumber`, `unitIds[]`, `lines[]` (`productId`, `quantity`), `shippedByUserId`, `shippedAt`.

### `fulfillment.FulfillmentOrderCancelled.v1`
- **When:** a standard order is cancelled by the seller (before picking starts) or by a manager/admin (before picked). Return-to-seller (`RS-`) orders are never cancelled.
- **Payload:** common fields, `previousStatus`, `reason` (optional; seller's own text, seller cancellations only), `reasonCode` (manager/admin cancellations only: `ITEM_NOT_FOUND`, `ITEM_DAMAGED`, `SELLER_REQUEST`, `ADDRESS_ISSUE`, `OTHER`; phase-4 decisions TL-33, TL-36; inbound uses its own list), `cancelledByUserId`, `cancelledAt`. The staff-only cancellation note is never published.

---

## Audit (all services)

Topic `audit.events` (multi-producer by ADR-0015), key = `resourceId`.

### `audit.AuditRecorded.v1`
- **When:** a critical action listed in a service file is committed. The event is written to the outbox in the same transaction.
- **Payload (ADR-0015):** `actorId`, `actorRoles`, `sellerId` (if seller-owned data), `action`, `resourceType`, `resourceId`, `occurredAt`, `traceId`, `details` (small object, no secrets, no unnecessary personal data).
- **Addition agreed in phase 2:** optional `warehouseId`. Producers set it whenever the resource belongs to a warehouse; it is required for warehouse-scoped manager queries (ADR-0017 A4). It is additive and compatible within `v1` (ADR-0006).
- **Users without a platform role** (seller applicants) are sent with `actorRoles` = `[]`. The field is always present and never `null`.
- **System actions** (e.g. reservations, automatic task assignment, attachment cleanup, tracking-mode restore) use `actorId` = `system:<service>` and `actorRoles` = `["SYSTEM"]` (ADR-0018).
- **Seller visibility:** activity-service shows sellers only entries whose `action` is on its seller-visible allowlist (see `activity-service.md`). Producers do not need to mark entries.
