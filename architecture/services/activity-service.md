# activity-service

Records the platform-wide **audit log** (ADR-0015) and delivers **in-app notifications** (no e-mail in v1). Both are fed by events.

| Item | Value |
|---|---|
| Base package | `com.wfp.activity` |
| Host port (IDE) | 8088 |
| Database / roles | `activity`; roles `activity_owner` (migrations) and `activity_app` (runtime) (ADR-0018) |
| Public path prefixes | `/api/v1/audit-entries` (seller view), `/api/v1/ops/audit-entries` (staff view), `/api/v1/notifications` |

Roles: Seller = `SELLER`, Worker = `WAREHOUSE_WORKER`, Manager = `WAREHOUSE_MANAGER`, Admin = `ADMIN`.

## Responsibilities

- **Audit log:** consume `audit.events` (`audit.AuditRecorded.v1`) from all services and store entries **append-only, kept indefinitely** (ADR-0015). Deduplicate by event ID. While the database is unavailable, consumption of `audit.events` pauses and retries without limit instead of dead-lettering after 3 attempts (exception to TL-9, UC-ACTIVITY-001 E2).
- **Audit queries:**
  - Admins see everything.
  - Managers see entries of their warehouses plus entries without a warehouse (ADR-0015 + ADR-0017 A4).
  - Sellers see entries of their own data in a **seller view**, restricted to the **seller-visible allowlist** below. The view shows action, resource type and ID, time, and actor **role only**. No actor ID or name, no `details`, no warehouse data (product owner decision + ADR-0017 C).
  - Workers have no audit access.
- **Notifications:** turn selected domain events into in-app notifications for an audience: a user (`sub`), a seller (all users of `sellerId`), all users with a role, or a role within a warehouse. Each user can list notifications, see the unread count and mark them read.
- Notifications addressed to sellers never contain warehouse or location data.
- **Retention:** notifications, their read marks and finished reminders are **purged after 90 days** by a daily job. Audit entries are kept indefinitely.

### Seller-visible audit actions (allowlist)

The allowlist is held in configuration (changeable without code changes). Entries whose action is not on it are never shown to sellers. Initial list:

| Producer | Actions |
|---|---|
| seller | `SELLER_PROFILE_UPDATED` |
| catalog | `PRODUCT_CREATED`, `PRODUCT_UPDATED`, `PRODUCT_DEACTIVATED`, `PRODUCT_REACTIVATED`, `TRACKING_MODE_RESTORED` |
| inbound | `INBOUND_SHIPMENT_SUBMITTED`, `INBOUND_SHIPMENT_CANCELLED`, `INBOUND_RECEIPT_RECORDED`, `INSPECTION_COMPLETED`, `PUT_AWAY_RECORDED` |
| inventory | `STOCK_ADJUSTED`, `QUARANTINE_LOT_CREATED`, `QUARANTINE_DECISION_MADE`, `QUARANTINE_DISPOSED`, `QUARANTINE_RETURNED`, `LOW_STOCK_THRESHOLD_CHANGED` |
| fulfillment | `FULFILLMENT_ORDER_CREATED`, `FULFILLMENT_ORDER_CANCELLED`, `FULFILLMENT_ORDER_PUT_ON_HOLD`, `RESERVATION_RETRIED`, `ORDER_PICKED`, `ORDER_PACKED`, `ORDER_SHIPPED`, `ORDER_TRACKING_CORRECTED`, `RETURN_TO_SELLER_ORDER_CREATED` |
| attachment | `ATTACHMENT_UPLOADED`, `ATTACHMENT_DELETED` (seller uploads only; staff uploads use the `STAFF_ATTACHMENT_*` actions, TL-37) |

Not seller-visible (examples): `INVENTORY_RESERVED`, `RESERVATION_FAILED`, `RESERVATION_RELEASED`, `STOCK_MOVED` (phase-4 PO-9), `STAFF_ATTACHMENT_UPLOADED`, `STAFF_ATTACHMENT_DELETED` (phase-4 TL-37), `TASK_REASSIGNED`, all warehouse, location, staff and absence actions, `SELLER_APPLICATION_*`, `SELLER_PROVISIONING_RETRIED`, `SELLER_PROVISIONING_FAILED`. System actors appear to sellers as role `SYSTEM`.

## Not responsible for

- Deciding which actions are critical (each producing service does, listed in its service file).
- E-mail, SMS, push (later; needs a mail ADR).
- Technical logs (ADR-0012).

## Owned aggregates

| Aggregate | Description |
|---|---|
| Audit entry | Immutable copy of one `AuditRecorded` event: actor ID and roles, seller ID, warehouse ID (optional), action, resource type and ID, occurred at, trace ID, details. |
| Notification | Audience, type, title, short text, link target (resource type + ID), created at, and per-user read state. Purged after 90 days. |
| Scheduled reminder | A pending reminder (v1: quarantine lot awaiting decision, due 14 days after creation), cancelled or finished. Purged 90 days after finishing. |

## REST API

| Method | Path | Description | Roles |
|---|---|---|---|
| GET | `/api/v1/audit-entries` | Seller view of allowlisted entries with the caller's `sellerId`. Filters `resourceType`, `resourceId`, `action`, `occurredFrom/To` | Seller |
| GET | `/api/v1/ops/audit-entries` | Full entries. Filters `actorId`, `sellerId`, `warehouseId`, `resourceType`, `resourceId`, `action`, `occurredFrom/To` | Manager (scoped), Admin |
| GET | `/api/v1/ops/audit-entries/{entryId}` | One entry with details | Manager (scoped), Admin |
| GET | `/api/v1/notifications` | Caller's notifications (resolved from token: `sub`, `seller_id`, `roles`, `warehouse_ids`). Filter `read` | All roles |
| GET | `/api/v1/notifications/unread-count` | Number of unread notifications | All roles |
| POST | `/api/v1/notifications/{notificationId}/mark-read` | Mark one as read for the caller | All roles |
| POST | `/api/v1/notifications/mark-all-read` | Mark all of the caller's notifications read | All roles |

No update or delete API for audit entries.

## Events

Published: none.

Consumed: `audit.events` (all producers) and the following, for notifications:

| Event | From | Notification to |
|---|---|---|
| `SellerApplicationSubmitted` | seller | All Admins: "New seller application" |
| `SellerApplicationApproved` / `SellerApplicationRejected` | seller | The applicant user |
| `InboundShipmentReceived` (with differences) | inbound | Seller: counted quantities differ from announced |
| `InboundShipmentCompleted` | inbound | Seller: stock available |
| `QuarantineLotCreated` | inventory | Seller: "Decision needed" (rejected at inspection or found damaged); schedules the 14-day reminder |
| `QuarantineLotDisposed` | inventory | Seller |
| `LowStockDetected` | inventory | Seller |
| `StockAdjusted` | inventory | Seller: product total changed, with reason (no warehouse or location) |
| `QuarantineDispositionDecided` | inventory | No notification; cancels the pending 14-day reminder of the lot |
| `FulfillmentOrderPutOnHold` | fulfillment | Seller |
| `FulfillmentOrderShipped` | fulfillment | Seller, with carrier and tracking number (also for return-to-seller orders) |
| `TaskCreated` (assignee set) | warehouse | The assignee |
| `TaskAssigned` | warehouse | The new assignee |
| `TaskCreated` (unassigned) / `TaskUnassigned` | warehouse | Managers of the task's warehouse: "Task without worker" |

**Quarantine reminder:** when a `QuarantineLotCreated` is processed, a reminder is scheduled. If no `QuarantineDispositionDecided` for that lot arrives within **14 days**, the seller receives a "Decision still needed" notification (once). There is no other automatic action; managers see undecided lots in `GET /api/v1/ops/quarantine-lots?status=AWAITING_DECISION` (inventory-service).

## Dependencies

- Sync: none (outgoing or incoming).
- Async: consumes the topics above. It holds no read models of other services; recipients are resolved at read time from the caller's token claims.

## Critical actions (audit)

None of its own (reading audit entries is not audited in v1).

## Domain error codes

None beyond the generic codes.

## Notes

- `audit.AuditRecorded.v1` carries an optional `warehouseId` field (additive, see [`events.md`](events.md)), needed for warehouse-scoped manager queries (ADR-0017 A4).
- System actors (`system:<service>`, role `SYSTEM`) follow ADR-0018.
