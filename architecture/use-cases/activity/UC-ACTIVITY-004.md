# Notify sellers, applicants and admins about business events

## Use case info

| Field | Value |
|---|---|
| Use case code | `UC-ACTIVITY-004` |
| Service(s) | `activity-service` (consumer); producers: seller-service, inbound-service, inventory-service, fulfillment-service |
| Actors | System |
| Goal | Sellers, applicants and Admins get an in-app notification when something happens that needs their attention or that they are waiting for, without any warehouse data in seller-facing texts. |

## Preconditions

- activity-service consumes `seller.seller-application.events`, `inbound.inbound-shipment.events`, `inventory.stock.events`, `inventory.quarantine-lot.events`, `fulfillment.fulfillment-order.events`.
- Notifications are a phase 2 feature (the tables come in a later migration than the audit tables).

## Trigger

One of the events in the table below. All other event types on these topics are ignored without an inbox row.

| Event | Condition | Type | Audience | Link | Content (title and body must include) |
|---|---|---|---|---|---|
| `seller.SellerApplicationSubmitted.v1` | always | `SELLER_APPLICATION_SUBMITTED` | `ROLE` `ADMIN` | `SELLER_APPLICATION` / `applicationId` | "New seller application"; `companyName`, `country` |
| `seller.SellerApplicationApproved.v1` | always | `SELLER_APPLICATION_APPROVED` | `USER` `applicantUserId` | `SELLER_APPLICATION` / `applicationId` | Application approved; `companyName` |
| `seller.SellerApplicationRejected.v1` | always | `SELLER_APPLICATION_REJECTED` | `USER` `applicantUserId` | `SELLER_APPLICATION` / `applicationId` | Application rejected; `reason`; may reapply |
| `inbound.InboundShipmentReceived.v1` | `hasDiscrepancy = true` | `INBOUND_COUNT_DIFFERENCE` | `SELLER` `sellerId` | `INBOUND_SHIPMENT` / `shipmentId` | Counted quantities differ from announced; `shipmentNumber` |
| `inbound.InboundShipmentCompleted.v1` | always | `INBOUND_COMPLETED` | `SELLER` | `INBOUND_SHIPMENT` / `shipmentId` | Stock available; `shipmentNumber` |
| `inventory.QuarantineLotCreated.v1` | always | `QUARANTINE_DECISION_NEEDED` | `SELLER` | `QUARANTINE_LOT` / `lotId` | "Decision needed"; `lotNumber`, `sku`, `quantity`, rejected at inspection (`sourceShipmentNumber`) or found damaged |
| `inventory.QuarantineLotDisposed.v1` | always | `QUARANTINE_LOT_DISPOSED` | `SELLER` | `QUARANTINE_LOT` / `lotId` | Lot disposed; `lotNumber`, `sku`, `quantity` |
| `inventory.LowStockDetected.v1` | always | `LOW_STOCK` | `SELLER` | `PRODUCT` / `productId` | Low stock; `sku`, `totalAvailable`, `threshold` |
| `inventory.StockAdjusted.v1` | always | `STOCK_ADJUSTED` | `SELLER` | `PRODUCT` / `productId` | Product total changed; `sku`, `quantityDelta`, `reasonCode`, `sellerNote` if present (no warehouse, no location; the staff-only `note` is not in the event) |
| `fulfillment.FulfillmentOrderPutOnHold.v1` | always | `FULFILLMENT_ORDER_ON_HOLD` | `SELLER` | `FULFILLMENT_ORDER` / `orderId` | Order on hold; `orderNumber`, `reason`, SKUs of `shortages` |
| `fulfillment.FulfillmentOrderShipped.v1` | always (both order types) | `FULFILLMENT_ORDER_SHIPPED` | `SELLER` | `FULFILLMENT_ORDER` / `orderId` | Order shipped; `orderNumber`, `carrier`, `trackingNumber` |

## Main flow

1. In one transaction the consumer inserts the event ID into `processed_event`; a duplicate is skipped.
2. It checks the condition (e.g. `hasDiscrepancy`); if not met, the event is acknowledged without an inbox row.
3. It renders title (max 200) and body (max 1000) from the English template of the notification type, using only the payload fields listed above.
4. It inserts one `notification` row: `dedup_key = <eventId>:<type>`, `type`, audience columns, `title`, `body`, `link_resource_type`, `link_resource_id`, `source_event_id`, `source_event_type`, `occurred_at` (business time from the payload), `created_at` (`ON CONFLICT (dedup_key) DO NOTHING`).
5. For `QuarantineLotCreated` the same transaction also schedules the 14-day reminder (UC-ACTIVITY-006).
6. Commit. Recipients see the notification on their next list or unread-count request (UC-ACTIVITY-007).

```mermaid
sequenceDiagram
    participant P as Producer
    participant K as Kafka
    participant A as activity-service
    actor R as Recipient
    P--)K: domain event
    K--)A: event
    A->>A: tx: inbox, condition, render template, INSERT notification (dedup_key)
    R->>A: GET /api/v1/notifications
    A-->>R: notification (audience matched from token)
```

## Alternative flows

- **A1 — `InboundShipmentReceived` without discrepancy:** ignored, no inbox row.
- **A2 — `QuarantineDispositionDecided`:** no notification; only cancels the reminder (UC-ACTIVITY-006).
- **A3 — Duplicate event after inbox purge:** the unique `dedup_key` prevents a second notification.

## Error flows

- **E1 — Required payload field for the template missing, or unparseable payload:** non-retryable, straight to the DLT `<topic>.dlt`, logged at `ERROR` (TL-9).
- **E1a — Database unavailable:** transient; retried 3 times, then DLT (TL-9).
- **E2 — Rendered text longer than the column:** the body is truncated to 1000 characters (title to 200) with an ellipsis; never fails the event.

## Business rules

- **BR-1:** Notifications are in-app only (no e-mail, SMS or push in v1).
- **BR-2:** A notification is stored once per audience, not once per recipient; recipients are resolved at read time from the token (UC-ACTIVITY-007).
- **BR-3:** Notifications for `SELLER` audiences and for applicants **never** contain warehouse IDs, codes or names, location codes or any per-warehouse data, and their link never points to a staff-only resource. Templates use only the fields listed in the table.
- **BR-3a:** For `StockAdjusted` only the optional `sellerNote` (max 500, written by the manager for the seller) is shown; the staff-only adjustment `note` is never carried by the event and never shown to sellers (PO-1).
- **BR-4:** There is no free JSON payload on notifications.
- **BR-5:** Each (event, type) produces at most one notification.
- **BR-6:** The frontend chooses the seller or ops route of the link from the caller's role.
- **BR-7:** Notifications are kept 90 days (UC-ACTIVITY-008).

## Validations

| Field / operation | Rule | Error result |
|---|---|---|
| Audience fields | `sellerId` (seller audiences) or `applicantUserId` (user audiences) present | No retry; DLT + `ERROR` log (TL-9) |
| Link | Resource ID present | No retry; DLT + `ERROR` log (TL-9) |

## Data created or changed

- `notification`: insert. `processed_event`: insert. (`scheduled_reminder` for `QuarantineLotCreated`, see UC-ACTIVITY-006.)

## Events published / consumed

- Consumed: see trigger table, plus `inventory.QuarantineDispositionDecided.v1` (UC-ACTIVITY-006).
- Published: none.

## Authorization

- Not applicable (event consumer).

## Audit and traceability

- Creating notifications is not audited. The `source_event_id` links each notification to its event.

## Open decisions

- Resolved: see phase-4-decisions.md TL-10 (notification endpoints accept any authenticated user, so rejected applicants can read their notification).
- Resolved: see phase-4-decisions.md PO-1 (`StockAdjusted` carries `sellerNote`, not the staff-only `note`; only `sellerNote` is shown).
- Exact English wording of the templates is not specified; only the required content is fixed here.

## Acceptance criteria

- [ ] A `FulfillmentOrderShipped` creates one `SELLER` notification for the order's seller whose body contains the order number, carrier and tracking number, also for `RETURN_TO_SELLER` orders.
- [ ] A `FulfillmentOrderPutOnHold` creates a seller notification with the order number and reason.
- [ ] An `InboundShipmentReceived` with `hasDiscrepancy = false` creates nothing; with `true` it creates `INBOUND_COUNT_DIFFERENCE`.
- [ ] A `SellerApplicationSubmitted` creates one notification visible to every user with role `ADMIN`.
- [ ] A `StockAdjusted` notification contains SKU, delta, reason and, if present, `sellerNote`, and no warehouse or location value from the event.
- [ ] For every seller-facing type, a test renders the template with an event that contains warehouse data and asserts that no warehouse ID, code or location code appears in title or body.
- [ ] The same event delivered twice creates one notification.
