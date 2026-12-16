# fulfillment-service

Runs outbound orders: **standard fulfillment orders** created by sellers after a marketplace sale, and **return-to-seller orders** for quarantined goods. It covers reservation result, picking, packing and shipping with a manually entered carrier and tracking number.

| Item | Value |
|---|---|
| Base package | `com.wfp.fulfillment` |
| Host port (IDE) | 8086 |
| Database / roles | `fulfillment`; roles `fulfillment_owner` (migrations) and `fulfillment_app` (runtime) (ADR-0018) |
| Public path prefixes | `/api/v1/fulfillment-orders` (seller view), `/api/v1/ops/fulfillment-orders` (staff view) |

Roles: Seller = `SELLER`, Worker = `WAREHOUSE_WORKER`, Manager = `WAREHOUSE_MANAGER`, Admin = `ADMIN`. Staff only see orders whose warehouse is in their `warehouse_ids`. Orders that have no warehouse yet (`AWAITING_RESERVATION`, `ON_HOLD`) are visible to the seller and Admins only; in `/ops` lists they appear for `ADMIN` only.

## Responsibilities

- **Seller creates an order** (business number prefix `FO-`, ADR-0018). **No warehouse in the request.**
  - Recipient: name, address, and **both phone and e-mail required**.
  - Lines: product + quantity, **one line per product**.
  - Optional marketplace reference: duplicates across orders are allowed.
  - Optional sales channel: **free text**, max 100 characters.
  - A synchronous read-only pre-check against inventory refuses the order immediately (`422 INSUFFICIENT_STOCK`) if no single warehouse can ship it.
- Order lifecycle:
  - `AWAITING_RESERVATION` -> `READY_FOR_PICKING` (inventory reserved and chose the warehouse) or `ON_HOLD` (reservation failed in a race);
  - a retry moves `ON_HOLD` -> `AWAITING_RESERVATION`;
  - then `PICKING` (picking task started) -> `PICKED` -> `PACKED` -> `SHIPPED`;
  - `CANCELLED` at any point allowed by the cancellation rules below.
- One order = one warehouse, one parcel, one carrier + tracking number (v1). No partial shipments.
- **Cancellation:**
  - The seller may cancel a standard order until picking has started (`AWAITING_RESERVATION`, `ON_HOLD`, `READY_FOR_PICKING`).
  - Managers and Admins may cancel a standard order until it is picked; this also covers short picks, since partial picks are not supported in v1.
  - Return-to-seller orders **cannot be cancelled by anyone** (the seller's decision is final).
- **Retry** of an `ON_HOLD` reservation by the seller or an Admin.
- Keep the **pick list** (allocation read model from `InventoryReserved`). Validate pick confirmations against it: exact allocated quantities per location and, for SERIALIZED, exactly the allocated barcodes (product owner decision: no substitution of units in v1).
- **Return-to-seller orders** (prefix `RS-`, ADR-0018):
  - Created automatically when the seller decides `RETURN_TO_SELLER` for a quarantine lot.
  - The recipient is the decision's return recipient. Name, phone, e-mail and address are all present, because inventory requires them, so the order meets the same mandatory recipient rules as standard orders.
  - The order starts directly in `READY_FOR_PICKING` (pick list = the lot's location and units) and cannot be cancelled.
  - Pick, pack and ship then work as for standard orders.
- **Packing photos:** max **10** per order.
- **Limits** (phase-4 decision TL-12; `422 VALIDATION_FAILED`): max **100 lines** per order; quantity per line **1–100 000**; max **10 packing photos**; parcel weight ≤ **1 000 kg**, each parcel dimension ≤ **300 cm**.
- Notify other services of each step by events (tasks, stock, notifications).

## Not responsible for

- Stock, reservations, choosing the warehouse (inventory).
- Task creation/assignment (warehouse).
- Carrier integration or label purchase (manual entry only in v1).
- Buyer entity (none; recipient data is part of the order).

## Owned aggregates

| Aggregate | Description |
|---|---|
| Fulfillment order | Number, seller, type (`STANDARD`, `RETURN_TO_SELLER`), quarantine lot reference (return only), external order reference, sales channel, recipient, lines (product snapshot, quantity), status, warehouse (once known), pick list, pick confirmation, parcel (weight, dimensions, attachment IDs), carrier, tracking number, timestamps and actors per step, hold reason. |

## REST API

Seller view (no warehouse, location or pick-list data):

| Method | Path | Description | Roles |
|---|---|---|---|
| GET | `/api/v1/fulfillment-orders` | List own orders, filter `status`, `type`, `q` (number or external reference), `createdFrom/To` | Seller, Admin (`sellerId` filter) |
| POST | `/api/v1/fulfillment-orders` | Create a standard order (recipient with required phone and e-mail, one line per product, free-text sales channel; pre-check against inventory). **Idempotency-Key required** | Seller |
| GET | `/api/v1/fulfillment-orders/{orderId}` | Details: status, lines, recipient, carrier and tracking number once shipped, hold reason, `packingAttachmentIds` (packing photo IDs, seller-visible; phase 4 PO-2) | Seller, Admin |
| POST | `/api/v1/fulfillment-orders/{orderId}/cancel` | Cancel a standard order until picking has started; `reason` optional | Seller |
| POST | `/api/v1/fulfillment-orders/{orderId}/retry-reservation` | Retry an `ON_HOLD` order (pre-check again; status back to `AWAITING_RESERVATION`) | Seller, Admin |

Staff view:

| Method | Path | Description | Roles |
|---|---|---|---|
| GET | `/api/v1/ops/fulfillment-orders` | List, filter `status`, `type`, `warehouseId`, `sellerId`, `q`. Warehouse-less orders are included for Admin only | Worker, Manager, Admin |
| GET | `/api/v1/ops/fulfillment-orders/{orderId}` | Details incl. warehouse, pick list with location codes and unit barcodes, parcel | Worker, Manager, Admin |
| POST | `/api/v1/ops/fulfillment-orders/{orderId}/pick` | Confirm picking (per allocation: quantity, scanned barcodes). From `READY_FOR_PICKING` or `PICKING`. **Idempotency-Key required** | Worker, Manager |
| POST | `/api/v1/ops/fulfillment-orders/{orderId}/pack` | Record packing (parcel weight, dimensions, up to 10 photo attachment IDs). From `PICKED` | Worker, Manager |
| POST | `/api/v1/ops/fulfillment-orders/{orderId}/ship` | Mark shipped with carrier and tracking number. From `PACKED`. **Idempotency-Key required** | Worker, Manager |
| POST | `/api/v1/ops/fulfillment-orders/{orderId}/correct-tracking` | Correct carrier and tracking number of a `SHIPPED` **`STANDARD`** order (`version` required; `RETURN_TO_SELLER` → `409 INVALID_STATE_TRANSITION`, TL-29); audited with old and new values; no business event in v1 (phase 4 PO-3, UC-FULFILLMENT-014) | Manager, Admin |
| POST | `/api/v1/ops/fulfillment-orders/{orderId}/cancel` | Cancel a standard order until picked; `reasonCode` **required** (`ITEM_NOT_FOUND`, `ITEM_DAMAGED`, `SELLER_REQUEST`, `ADDRESS_ISSUE`, `OTHER`; seller-visible) plus optional staff-only `note` (max 1000) (phase 4 PO-4, TL-33, TL-36). Return-to-seller orders: `409 CANCELLATION_NOT_ALLOWED` | Manager, Admin |

Task assignment is **not a lock** (product owner decision): any in-scope worker or manager may pick, pack and ship; only the warehouse boundary is enforced, and the audit log records who did the work. Shipping has no task; staff work from the list of `PACKED` orders of their warehouse.

Recipient personal data is returned only to the owning seller and in-scope staff, and is never logged (api-conventions section 10).

## Events

Published (topic `fulfillment.fulfillment-order.events`, key `orderId`):

| Event | When |
|---|---|
| `FulfillmentOrderCreated` | Order created (both types) |
| `FulfillmentOrderReservationRetried` | Retry of an `ON_HOLD` order |
| `FulfillmentOrderPutOnHold` | `InventoryReservationFailed` received |
| `FulfillmentOrderReadyForPicking` | Reservation confirmed (standard) or return order created |
| `FulfillmentOrderPicked` | Pick confirmed |
| `FulfillmentOrderPacked` | Packing recorded |
| `FulfillmentOrderShipped` | Carrier and tracking number recorded |
| `FulfillmentOrderCancelled` | Cancelled |

Consumed:

| Event | From | Reaction |
|---|---|---|
| `Product*` | catalog | Product read model (validate lines: own, active; SKU snapshot) |
| `InventoryReserved` | inventory | Set warehouse and pick list, status `READY_FOR_PICKING`, publish `FulfillmentOrderReadyForPicking`. If the order was cancelled meanwhile, it stays cancelled (inventory releases on the cancel event) |
| `InventoryReservationFailed` | inventory | Status `ON_HOLD`, publish `FulfillmentOrderPutOnHold` |
| `QuarantineDispositionDecided` (decision `RETURN_TO_SELLER`) | inventory | Create a return-to-seller order and publish `FulfillmentOrderCreated` + `FulfillmentOrderReadyForPicking` |
| `TaskStarted` (type `PICKING`) | warehouse | Status `PICKING`; seller cancellation no longer possible |

## Dependencies

| Type | Target | Purpose |
|---|---|---|
| Sync | inventory `POST /internal/v1/availability-checks` | Pre-check on create (and on retry) |
| Sync | attachment `POST /internal/v1/attachment-validations` | On pack with photos |
| Async | catalog, inventory, warehouse | See consumed events |
| Async consumers | inventory, warehouse, attachment, activity | — |

Each request makes at most one synchronous call. Read models: product summary (catalog); reservation allocation / pick list (inventory).

## Critical actions (audit)

`FULFILLMENT_ORDER_CREATED`, `FULFILLMENT_ORDER_CANCELLED`, `FULFILLMENT_ORDER_PUT_ON_HOLD`, `RESERVATION_RETRIED`, `ORDER_PICKED`, `ORDER_PACKED`, `ORDER_SHIPPED`, `ORDER_TRACKING_CORRECTED`, `RETURN_TO_SELLER_ORDER_CREATED`. Audit events carry `warehouseId` once known.

## Domain error codes

`INSUFFICIENT_STOCK`, `PRODUCT_INACTIVE`, `PRODUCT_NOT_FOUND`, `DUPLICATE_PRODUCT_LINE`, `TOO_MANY_ATTACHMENTS`, `CANCELLATION_NOT_ALLOWED`, `PICK_MISMATCH`, `ORDER_NOT_ON_HOLD`, `INVALID_ATTACHMENT`, `TRACKING_NUMBER_REQUIRED`.

## Notes

- Race between a seller's cancel and a worker starting the picking task: the start reaches this service by event, so a cancel in the same second can still be accepted. The task is then cancelled and the worker sees it. This is accepted.
