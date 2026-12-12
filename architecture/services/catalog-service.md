# catalog-service

Manages each seller's products. It is the **reference implementation** for cross-cutting concerns (ADR-0003, phase 0).

| Item | Value |
|---|---|
| Base package | `com.wfp.catalog` |
| Host port (IDE) | 8082 |
| Database / roles | `catalog`; roles `catalog_owner` (migrations) and `catalog_app` (runtime) (ADR-0018) |
| Public path prefix | `/api/v1/products` |

Roles: Seller = `SELLER`, Worker = `WAREHOUSE_WORKER`, Manager = `WAREHOUSE_MANAGER`, Admin = `ADMIN`.

## Responsibilities

- Create, update, deactivate and reactivate products of a seller:
  - SKU: editable, unique per seller, case-insensitive;
  - name, description;
  - weight and dimensions (all **required**);
  - tracking mode (`QUANTITY` / `SERIALIZED`);
  - optional barcode (GTIN/EAN; **not** unique).
- Inactive products can still be edited.
- Lock the tracking mode once the product appears in any submitted inbound shipment (product owner decision).
- Publish product state so other services keep read models.

## Not responsible for

- Stock, reservations and low-stock thresholds (inventory).
- Marketplace listings, prices (out of scope).
- Product images (not in v1; would use attachment IDs later).

## Owned aggregates

| Aggregate | Description |
|---|---|
| Product | A seller-owned catalog item with SKU, name, physical attributes, tracking mode, tracking-mode lock flag and active flag. Belongs to exactly one seller. |

## REST API

| Method | Path | Description | Roles |
|---|---|---|---|
| GET | `/api/v1/products` | List products, filter `q`, `sku`, `active`, `trackingMode`; staff may filter `sellerId`. Sort fields `sku`, `name`, `createdAt`, `updatedAt` (default `createdAt,desc`) | Seller (own), Worker, Manager, Admin |
| POST | `/api/v1/products` | Create product. `409 DUPLICATE_SKU` on duplicate SKU for this seller (case-insensitive) | Seller |
| GET | `/api/v1/products/{productId}` | Product details | Seller (own), Worker, Manager, Admin |
| PUT | `/api/v1/products/{productId}` | Update editable fields incl. SKU (with `version`), also when inactive. Changing a locked tracking mode returns `422` | Seller (own) |
| POST | `/api/v1/products/{productId}/deactivate` | Deactivate: blocks new inbound shipments and orders, existing stock stays. Already inactive: `409 INVALID_STATE_TRANSITION` | Seller (own), Admin |
| POST | `/api/v1/products/{productId}/reactivate` | Reactivate. Already active: `409 INVALID_STATE_TRANSITION` | Seller (own), Admin |

Products have no warehouse dimension, so one shared schema is used for sellers and staff (ADR-0017 C5). Idempotency-Key: accepted on POST, not required.

### Internal API

| Method | Path | Description | Caller |
|---|---|---|---|
| GET | `/internal/v1/products` | Paginated product snapshots for read-model backfill (filter `updatedFrom`) | inbound, inventory, fulfillment (client credentials) |

## Events

Published (topic `catalog.product.events`, key `productId`):

| Event | When |
|---|---|
| `ProductCreated` | Product created |
| `ProductUpdated` | Editable fields changed or tracking mode locked |
| `ProductDeactivated` | Deactivated |
| `ProductReactivated` | Reactivated |

All four carry the product snapshot (`ProductSnapshot` in [`events.md`](events.md): the fields consumers need, including `barcode`; not `description`).

Consumed:

| Event | From | Reaction |
|---|---|---|
| `InboundShipmentSubmitted` | inbound | Lock the tracking mode of every product in the shipment. If the product's current mode differs from the line's submitted `trackingMode` (race with an edit), **restore the submitted mode**, which is authoritative, and write audit `TRACKING_MODE_RESTORED` with the system actor. Publishes `ProductUpdated` if anything changed |

## Dependencies

- Sync outgoing: none. Sync incoming: none from domain services (only backfill).
- Async consumers of its events: inbound, inventory, fulfillment.

Read models: none.

## Critical actions (audit)

`PRODUCT_CREATED`, `PRODUCT_UPDATED`, `PRODUCT_DEACTIVATED`, `PRODUCT_REACTIVATED`, `TRACKING_MODE_RESTORED` (system actor `system:catalog-service`, ADR-0018).

## Domain error codes

`DUPLICATE_SKU` (`409`), `TRACKING_MODE_LOCKED` (`422`), plus the generic `INVALID_STATE_TRANSITION` (`409`) for deactivate/reactivate in the wrong state.

## Notes

- Tracking-mode lock timing: the lock is set when a shipment is **submitted**. inbound-service takes a tracking-mode snapshot from its read model at submission; that snapshot is authoritative (see the consumed-event reaction above).
- IDs are UUIDv7 (ADR-0018).
