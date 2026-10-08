# activity-service

Records the platform-wide **audit log** (ADR-0015) and delivers **in-app notifications** (no e-mail in v1). Both are fed by events.

| Item | Value |
|---|---|
| Base package | `com.wfp.activity` |
| Host port (IDE) | 8088 |
| Database / role | `activity` / `activity_app` |
| Public path prefixes | `/api/v1/audit-entries` (seller view), `/api/v1/ops/audit-entries` (staff view), `/api/v1/notifications` |

Roles: Seller = `SELLER`, Worker = `WAREHOUSE_WORKER`, Manager = `WAREHOUSE_MANAGER`, Admin = `ADMIN`.

## Responsibilities

- **Audit log:** consume `audit.events` (`audit.AuditRecorded.v1`) from all services and store entries **append-only, kept indefinitely** (ADR-0015). Deduplicate by event ID.
- **Audit queries:**
  - Admins see everything.
  - Managers see entries of their warehouses plus entries without a warehouse (ADR-0015 + ADR-0017 A4).
  - Sellers see entries of their own data in a **seller view**: action, resource type and ID, time, actor **role only**. No actor ID or name, no `details`, no warehouse data (product owner decision + ADR-0017 C).
  - Workers have no audit access.
- **Notifications:** turn selected domain events into in-app notifications for an audience: a user (`sub`), a seller (all users of `sellerId`), all users with a role, or a role within a warehouse. Each user can list notifications, see the unread count and mark them read.
- Notifications addressed to sellers never contain warehouse or location data.

## Not responsible for

- Deciding which actions are critical (each producing service does, listed in its service file).
- E-mail, SMS, push (later; needs a mail ADR).
- Technical logs (ADR-0012).

## Owned aggregates

| Aggregate | Description |
|---|---|
| Audit entry | Immutable copy of one `AuditRecorded` event: actor ID and roles, seller ID, warehouse ID (optional), action, resource type and ID, occurred at, trace ID, details. |
| Notification | Audience, type, title, short text, link target (resource type + ID), created at, and per-user read state. |

## REST API

| Method | Path | Description | Roles |
|---|---|---|---|
| GET | `/api/v1/audit-entries` | Seller view of entries with the caller's `sellerId`. Filters `resourceType`, `resourceId`, `action`, `occurredFrom/To` | Seller |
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
| `QuarantineLotCreated` | inventory | Seller: "Decision needed for rejected items" |
| `QuarantineLotDisposed` | inventory | Seller |
| `LowStockDetected` | inventory | Seller |
| `StockAdjusted` | inventory | Seller: product total changed, with reason (no warehouse or location) |
| `QuarantineDispositionDecided` | inventory | No notification; cancels the pending 14-day reminder of the lot |
| `FulfillmentOrderPutOnHold` | fulfillment | Seller |
| `FulfillmentOrderShipped` | fulfillment | Seller, with carrier and tracking number (also for return-to-seller orders) |
| `TaskAssigned` | warehouse | The assignee |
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

- `audit.AuditRecorded.v1` gets an optional `warehouseId` field (additive, see [`events.md`](events.md)), needed for warehouse-scoped manager queries (ADR-0017 A4).
