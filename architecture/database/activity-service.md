# activity-service: Data Model

- **Status:** Phase 3 draft (db-designer), aligned with ADR-0018, waiting for approval.
- **Service definition:** [`../services/activity-service.md`](../services/activity-service.md)
- **Binding inputs:**
  - ADR-0006: inbox and idempotent consumers, CloudEvents.
  - ADR-0007: PostgreSQL 18, Flyway, UUID IDs, no cross-service FKs, `timestamptz` UTC, `seller_id` on seller-owned tables.
  - ADR-0015: audit is append-only and kept indefinitely.
  - ADR-0017: warehouse scope via `warehouse_ids`; no warehouse data for sellers.
  - **ADR-0018**: UUIDv7, `uuid` user IDs, system actor `system:<service>`, enums as `varchar` + CHECK, canonical `processed_event`, owner and app roles.
  - [`api-conventions.md`](../api-conventions.md) and [`events.md`](../services/events.md).
- **Database / roles:** database `activity`. The owner role `activity_owner` is used by Flyway only; the app role `activity_app` is used by the running service (ADR-0018 decision 7).

## 1. Overview

| Table | Purpose | Mutability | Growth |
|---|---|---|---|
| `audit_entry` | One immutable row per `audit.AuditRecorded.v1` event | **Append-only**, enforced by triggers and grants (section 3.2) | Unbounded, kept indefinitely |
| `notification` | One in-app notification for one audience (a user, a seller, a role, or a role within a warehouse) | Immutable after insert | **Purged after 90 days** |
| `notification_read` | Per-user read mark of a notification (row exists = read) | Insert-only | Purged with its notification (cascade) |
| `scheduled_reminder` | Delayed notifications; v1 has one kind: the 14-day quarantine decision reminder | Status changes (section 5.1) | Small; finished rows purged after 90 days |
| `processed_event` | Inbox (ADR-0006, canonical shape of ADR-0018 6.2) | Insert-only | Purged after 30 days |

No `outbox_event` and no `idempotency_record` table:
- The service publishes no events and emits no audit events of its own.
- The only write APIs (mark read, mark all read) are naturally idempotent.

No read models of other services: recipients are resolved from the caller's token claims at read time. The only copied data is the short text of notifications and the small seller-safe lot snapshot in `scheduled_reminder.payload`. Both are written once from event payloads.

The seller-visible audit allowlist is **configuration, not a table** (section 3.3).

**Phasing:**
- `audit_entry` and `processed_event` belong to the MVP (phase 1, "audit only").
- `notification`, `notification_read` and `scheduled_reminder` come with phase 2, in a later Flyway migration that does not touch the audit tables.

## 2. ERD

```mermaid
erDiagram
    audit_entry {
        uuid id PK
        uuid event_id UK "CloudEvents id"
        varchar event_type
        varchar event_source
        text actor_id "sub or system:<service>"
        text_array actor_roles
        uuid seller_id "nullable, ID only"
        uuid warehouse_id "nullable, ID only"
        varchar action
        varchar resource_type
        varchar resource_id
        timestamptz occurred_at
        varchar trace_id
        jsonb details
        timestamptz recorded_at
    }

    notification {
        uuid id PK
        varchar dedup_key UK
        varchar type
        varchar audience_type
        uuid audience_user_id "nullable"
        uuid audience_seller_id "nullable"
        varchar audience_role "nullable"
        uuid audience_warehouse_id "nullable"
        varchar audience_key "generated, stored"
        varchar title
        varchar body
        varchar link_resource_type "nullable"
        uuid link_resource_id "nullable"
        uuid source_event_id "nullable"
        varchar source_event_type "nullable"
        timestamptz occurred_at
        timestamptz created_at
    }

    notification_read {
        uuid user_id PK
        uuid notification_id PK, FK
        timestamptz read_at
    }

    scheduled_reminder {
        uuid id PK
        varchar reminder_type
        varchar subject_type
        uuid subject_id
        uuid seller_id
        timestamptz due_at
        varchar status
        jsonb payload
        uuid created_by_event_id "nullable"
        uuid cancelled_by_event_id "nullable"
        uuid notification_id FK "nullable"
        timestamptz sent_at "nullable"
        timestamptz cancelled_at "nullable"
        timestamptz created_at
        timestamptz updated_at
        bigint version
    }

    processed_event {
        uuid event_id PK
        varchar event_type
        varchar topic
        timestamptz processed_at
    }

    notification ||--o{ notification_read : "read by users"
    scheduled_reminder |o--o| notification : "produces when due"
```

`audit_entry` and `processed_event` have no relationships. These columns hold IDs owned by other services or by Keycloak and never have foreign keys (ADR-0007, ADR-0018 decision 11): `seller_id`, `warehouse_id`, `actor_id`, `audience_*`, `user_id`, `link_resource_id` and `subject_id`.

All primary keys `id` are UUIDv7 generated by the application (ADR-0018 decision 1).

## 3. Tables

### 3.1 `audit_entry`

Immutable copy of one `audit.AuditRecorded.v1` event (ADR-0015, `events.md`).

| Column | Type | Null | Default | Description |
|---|---|---|---|---|
| `id` | `uuid` | NOT NULL | (application, UUIDv7) | Entry ID (`entryId` in the API). Time-ordered, so inserts go to the right edge of the index. |
| `event_id` | `uuid` | NOT NULL | | CloudEvents `id`. Permanent deduplication key. |
| `event_type` | `varchar(200)` | NOT NULL | | CloudEvents `type`, e.g. `audit.AuditRecorded.v1`. Lets a future `v2` live in the same table. |
| `event_source` | `varchar(100)` | NOT NULL | | CloudEvents `source`, e.g. `/inventory-service` (producing service) |
| `actor_id` | `text` | NOT NULL | | `actorId`: the Keycloak `sub` (UUID string) of a user, or `system:<service>` for system actions (ADR-0018 decision 2). This is the only text actor column in the system. |
| `actor_roles` | `text[]` | NOT NULL | | `actorRoles`, e.g. `{WAREHOUSE_MANAGER}` or `{SYSTEM}`; `{}` for a user without a platform role (UC-ACTIVITY-001 A4). Values are stored as received: they are foreign values, and consumers tolerate unknown enum values (ADR-0006). |
| `seller_id` | `uuid` | NULL | | `sellerId` if the data is seller-owned. Tenant filter of the seller view. |
| `warehouse_id` | `uuid` | NULL | | Optional `warehouseId`. Scope filter for managers. |
| `action` | `varchar(100)` | NOT NULL | | `action`, `UPPER_SNAKE_CASE`, e.g. `STOCK_ADJUSTED`. Seller visibility is decided by the allowlist (3.3). |
| `resource_type` | `varchar(100)` | NOT NULL | | `resourceType`, `UPPER_SNAKE_CASE`, e.g. `FULFILLMENT_ORDER` |
| `resource_id` | `varchar(100)` | NOT NULL | | `resourceId`. Normally a UUID string; stored as text so an unexpected format never sends an audit event to the dead-letter topic. |
| `occurred_at` | `timestamptz` | NOT NULL | | `occurredAt`: business time of the action (UTC). Default sort key. |
| `trace_id` | `varchar(64)` | NULL | | `traceId` (W3C trace ID, 32 hex characters) |
| `details` | `jsonb` | NOT NULL | `'{}'::jsonb` | `details` object. **Staff view only**; never returned to sellers. |
| `recorded_at` | `timestamptz` | NOT NULL | `now()` | When activity-service stored the entry (ingestion time) |

There is no `updated_at`, `version` or `created_by`: rows never change, and the business author is `actor_id`.

**Keys and constraints**

| Name | Kind | Definition |
|---|---|---|
| `pk_audit_entry` | PK | `(id)` |
| `uq_audit_entry_event_id` | UNIQUE | `(event_id)`: permanent duplicate guard (inbox rows are purged after 30 days) |
| `ck_audit_entry_action_format` | CHECK | `action ~ '^[A-Z][A-Z0-9_]*$'` |
| `ck_audit_entry_resource_type_format` | CHECK | `resource_type ~ '^[A-Z][A-Z0-9_]*$'` |
| `ck_audit_entry_details_object` | CHECK | `jsonb_typeof(details) = 'object'` |

The size of `details` is not checked in the database, because a violated constraint would send the event to the dead-letter topic. Instead, the consumer replaces details larger than 16 KB with `{"truncated": true}` and logs a warning (ADR-0015 says "small object").

**Indexes**

| Index | Columns | Serves |
|---|---|---|
| `pk_audit_entry` | `(id)` | `GET /api/v1/ops/audit-entries/{entryId}` |
| `uq_audit_entry_event_id` | `(event_id)` | Dedup on insert (`INSERT ... ON CONFLICT (event_id) DO NOTHING`) |
| `ix_audit_entry_occurred_at` | `(occurred_at DESC, id DESC)` | Admin list without filters, `occurredFrom/To` ranges, `action` filter (index walk plus row filter), and the manager query when most rows match |
| `ix_audit_entry_seller` | `(seller_id, occurred_at DESC, id DESC) WHERE seller_id IS NOT NULL` | Seller view (`seller_id = :tokenSellerId AND action = ANY(:allowlist)`, allowlist applied as a row filter); ops filter `sellerId` |
| `ix_audit_entry_warehouse` | `(warehouse_id, occurred_at DESC, id DESC)` (NULLs included) | Manager scope `(warehouse_id = ANY(:warehouseIds) OR warehouse_id IS NULL)`; ops filter `warehouseId` |
| `ix_audit_entry_resource` | `(resource_type, resource_id, occurred_at DESC)` | History of one resource (`resourceType` + `resourceId`) in both views; seller, allowlist and scope conditions are row filters on the small result |
| `ix_audit_entry_actor` | `(actor_id, occurred_at DESC)` | Ops filter `actorId` ("what did this user or system do") |

There is no dedicated `action` index: `action` has low selectivity and is always combined with a seller, a time range or another filter. Add `(action, occurred_at DESC)` only if monitoring shows the need.

**Query rules for implementers**
- Sort is fixed to `occurredAt` (descending by default), with `id` as tie-breaker for stable pages. Exact `totalElements` counts are used in v1.
- **Seller view:** always `seller_id = <token seller_id> AND action = ANY(<allowlist>)` (3.3).
  - It returns only `id`, `action`, `resource_type`, `resource_id`, `occurred_at` and `actor_roles`.
  - It never returns `actor_id`, `warehouse_id`, `details`, `trace_id` or `event_*`.
  - A system actor therefore appears only as role `SYSTEM`.
- **Manager:** always `(warehouse_id = ANY(<token warehouse_ids>) OR warehouse_id IS NULL)`.
  - An empty claim returns an empty page (deny by default).
  - A `warehouseId` filter is intersected with the claim.
  - A single entry outside the scope returns `404`.
- **Admin:** no scope condition.

### 3.2 Immutability of `audit_entry`

Append-only is enforced at three levels:

1. **Database triggers** (always effective, also against the owner role):
   - `trg_audit_entry_no_update_delete`: `BEFORE UPDATE OR DELETE ... FOR EACH ROW`. It raises an exception (`SQLSTATE 55000`, message "audit_entry is append-only").
   - `trg_audit_entry_no_truncate`: `BEFORE TRUNCATE ... FOR EACH STATEMENT`. It raises the same exception.
   - A future data fix would have to drop a trigger in a Flyway migration, which is explicit and visible in review.
2. **Grants** (ADR-0018 decision 7): `activity_owner` owns the table. `activity_app` receives only `SELECT, INSERT` on `audit_entry`, with an explicit `REVOKE UPDATE, DELETE, TRUNCATE ON audit_entry FROM activity_app`. This revoke also covers rights from the owner's default privileges. Because `activity_app` is not the owner, it cannot grant these rights back to itself.
   - The other tables keep the normal DML grants. Their retention purges need `DELETE` on `notification`, `notification_read`, `scheduled_reminder` and `processed_event`.
3. **Application:** the JPA entity is `@Immutable`, the repository exposes only insert and read methods, and the API has no update or delete endpoint.

### 3.3 Seller-visible audit allowlist

The product owner decided that sellers see only allowlisted **actions** (service definition, "Seller-visible audit actions").

- **Where it lives:** application configuration (`application.yml`), not a table. The property is `activity.audit.seller-visible-actions`, a list of action names, overridable by environment variable. It is bound to a `Set<String>` at startup.
  - The initial list is the one in the service definition.
  - Changing it needs a configuration change and restart, but no code change or migration.
- **Why not a table:** the list changes only together with producer changes (new critical actions), which are reviewed anyway. A table would need an admin API or SQL access, neither of which exists in v1.
  - If a runtime-editable list is wanted later, a table `seller_visible_audit_action(action varchar(100) PK)` can replace the property without changing `audit_entry`.
- **Query:** the allowlist is applied at query time, never stored per row. A changed list therefore applies to old entries too.
  - The query is `WHERE seller_id = :sellerId AND action = ANY(:allowlist) [AND resource_type = :rt AND resource_id = :rid] [AND action = :action] [AND occurred_at >= :from AND occurred_at < :to] ORDER BY occurred_at DESC, id DESC`.
  - An `action` filter outside the allowlist returns an empty page, not an error.
  - Served by `ix_audit_entry_seller` (or `ix_audit_entry_resource` when a resource is given). Most entries of a seller are on the allowlist, so the row filter discards little.
- The allowlist only filters the **seller view**. Managers and Admins see all entries within their scope.

### 3.4 Growth and partitioning

- **Estimate:** each fulfillment order or inbound shipment produces roughly 5 to 10 entries. At 10,000 orders per day that is about 100,000 entries per day, about 36 million per year, and about 20 to 40 GB per year including indexes. The expected v1 volume is several orders of magnitude lower.
- **Decision for v1: no partitioning.**
  - B-tree indexes with `occurred_at` as the second key keep the paginated queries fast at tens of millions of rows.
  - Partitioning would force the partition key into every unique constraint, so `uq_audit_entry_event_id` could no longer be global.
  - It would also add operational work (creating future partitions) without a v1 benefit.
- **Migration path when needed** (trigger: more than about 50 million rows, or slow time-range queries):
  1. Create a new table partitioned by `RANGE (occurred_at)` with monthly partitions.
  2. Add a matching `CHECK (occurred_at < <cut-over>)` to the existing table and attach it as the "historic" partition. No data is copied.
  3. From then on, deduplicate through `processed_event` plus a unique `(event_id, occurred_at)` per partition.
  4. Old partitions may later be moved to cheaper tablespaces, but never deleted (kept indefinitely).
- **Counting:** exact `COUNT(*)` for `totalElements` is accepted for v1 (product owner). When the table grows, require an `occurredFrom` filter on the ops list or move to cursor pagination (api-conventions section 6).

### 3.5 `notification`, `notification_read`

**Audience model.** A notification is stored **once per audience**, not once per recipient, because the service has no user list (recipients are resolved from the token). The audience is one of:

| `audience_type` | Set columns | Matches a caller who has |
|---|---|---|
| `USER` | `audience_user_id` | `sub = audience_user_id` |
| `SELLER` | `audience_seller_id` | role `SELLER` and `seller_id = audience_seller_id` |
| `ROLE` | `audience_role` | `audience_role` in `roles` |
| `WAREHOUSE_ROLE` | `audience_role`, `audience_warehouse_id` | `audience_role` in `roles` and `audience_warehouse_id` in `warehouse_ids` |

The generated column `audience_key` turns this into one indexable value. The API computes the caller's key set from the token and queries `audience_key = ANY(:keys)`. The caller's keys are:
- `U:<sub>`;
- `S:<seller_id>` (only with role `SELLER`);
- `R:<role>` for each role;
- `WR:<warehouseId>:<role>` for each warehouse in `warehouse_ids` and each staff role.

`ADMIN` is **not** unrestricted here, because notifications are personal. An Admin sees only notifications addressed to them, to `ROLE ADMIN`, or (if they also hold a staff role and claim) to their warehouses.

#### `notification`

| Column | Type | Null | Default | Description |
|---|---|---|---|---|
| `id` | `uuid` | NOT NULL | (application, UUIDv7) | `notificationId` |
| `dedup_key` | `varchar(200)` | NOT NULL | | Idempotency key: `<source event id>:<type>` for event-driven notifications, `REMINDER:<reminder id>` for reminders. Ensures "at most once" even after the inbox row is purged. |
| `type` | `varchar(50)` | NOT NULL | | Notification type (list below) |
| `audience_type` | `varchar(20)` | NOT NULL | | `USER`, `SELLER`, `ROLE`, `WAREHOUSE_ROLE` |
| `audience_user_id` | `uuid` | NULL | | Keycloak `sub` (e.g. `applicantUserId`, `assigneeUserId`) |
| `audience_seller_id` | `uuid` | NULL | | Seller ID. Also serves as the `seller_id` tenant column (ADR-0007) for seller-addressed rows. |
| `audience_role` | `varchar(30)` | NULL | | `ADMIN`, `WAREHOUSE_MANAGER`, `WAREHOUSE_WORKER`, `SELLER` |
| `audience_warehouse_id` | `uuid` | NULL | | Warehouse ID (only `WAREHOUSE_ROLE`) |
| `audience_key` | `varchar(200)` | NOT NULL | `GENERATED ALWAYS AS (...) STORED` | `U:`, `S:`, `R:` or `WR:` key (see above). Must be `STORED`, because PostgreSQL 18 defaults to virtual generated columns, which cannot be indexed. |
| `title` | `varchar(200)` | NOT NULL | | Short English title, e.g. "Decision needed for rejected items" |
| `body` | `varchar(1000)` | NOT NULL | | Short English text, rendered when the event is consumed |
| `link_resource_type` | `varchar(50)` | NULL | | Target resource of the UI link (list below) |
| `link_resource_id` | `uuid` | NULL | | Target resource ID |
| `source_event_id` | `uuid` | NULL | | CloudEvents `id` of the triggering event (NULL for reminders) |
| `source_event_type` | `varchar(200)` | NULL | | CloudEvents `type` of the triggering event |
| `occurred_at` | `timestamptz` | NOT NULL | | Business time of the underlying fact (from the payload; the due time for reminders) |
| `created_at` | `timestamptz` | NOT NULL | `now()` | When the notification was created. List sort key and retention key. |

The notification itself never changes, so it has no `updated_at` or `version`. Per-user state lives in `notification_read`.

**Content rule (ADR-0017 C):**
- For `SELLER` audiences and for `USER` notifications sent to applicants, `title` and `body` never contain warehouse codes or names, location codes or any per-warehouse data.
- The link never points to a staff-only resource.
- This is enforced by the text templates (one per type) and by tests. There is deliberately **no free JSON payload column**, so no warehouse data can leak through untyped fields.

**Allowed values**

| `type` | Source | Audience | Link |
|---|---|---|---|
| `SELLER_APPLICATION_SUBMITTED` | `seller.SellerApplicationSubmitted.v1` | `ROLE ADMIN` | `SELLER_APPLICATION` |
| `SELLER_APPLICATION_APPROVED` | `seller.SellerApplicationApproved.v1` | `USER applicantUserId` | `SELLER_APPLICATION` |
| `SELLER_APPLICATION_REJECTED` | `seller.SellerApplicationRejected.v1` | `USER applicantUserId` | `SELLER_APPLICATION` |
| `INBOUND_COUNT_DIFFERENCE` | `inbound.InboundShipmentReceived.v1` with `hasDiscrepancy = true` | `SELLER` | `INBOUND_SHIPMENT` |
| `INBOUND_COMPLETED` | `inbound.InboundShipmentCompleted.v1` | `SELLER` | `INBOUND_SHIPMENT` |
| `QUARANTINE_DECISION_NEEDED` | `inventory.QuarantineLotCreated.v1` (rejected at inspection or found damaged) | `SELLER` | `QUARANTINE_LOT` |
| `QUARANTINE_DECISION_REMINDER` | `scheduled_reminder` (14 days) | `SELLER` | `QUARANTINE_LOT` |
| `QUARANTINE_LOT_DISPOSED` | `inventory.QuarantineLotDisposed.v1` | `SELLER` | `QUARANTINE_LOT` |
| `LOW_STOCK` | `inventory.LowStockDetected.v1` | `SELLER` | `PRODUCT` |
| `STOCK_ADJUSTED` | `inventory.StockAdjusted.v1` (product, `quantityDelta`, `reasonCode`, `sellerNote` if present; never the staff-only `note` (phase-4 decision PO-1); no warehouse or location) | `SELLER` | `PRODUCT` (not the staff-only adjustment) |
| `FULFILLMENT_ORDER_ON_HOLD` | `fulfillment.FulfillmentOrderPutOnHold.v1` | `SELLER` | `FULFILLMENT_ORDER` |
| `FULFILLMENT_ORDER_SHIPPED` | `fulfillment.FulfillmentOrderShipped.v1` (carrier and tracking number in `body`; also `RETURN_TO_SELLER`) | `SELLER` | `FULFILLMENT_ORDER` |
| `TASK_ASSIGNED` | `warehouse.TaskCreated.v1` with `assigneeUserId` set, and `warehouse.TaskAssigned.v1` (new assignee) | `USER assigneeUserId` | `TASK` |
| `TASK_WITHOUT_WORKER` | `warehouse.TaskCreated.v1` with `status = UNASSIGNED`, and `warehouse.TaskUnassigned.v1` | `WAREHOUSE_ROLE <warehouseId> WAREHOUSE_MANAGER` | `TASK` |

`link_resource_type` values: `SELLER_APPLICATION`, `INBOUND_SHIPMENT`, `QUARANTINE_LOT`, `PRODUCT`, `FULFILLMENT_ORDER`, `TASK`. The frontend picks the seller or ops route from the caller's role.

Following ADR-0018 decision 3, `type` and `link_resource_type` are checked against these lists. A new notification type is added by a migration together with its template.

**Keys and constraints**

| Name | Kind | Definition |
|---|---|---|
| `pk_notification` | PK | `(id)` |
| `uq_notification_dedup_key` | UNIQUE | `(dedup_key)` |
| `ck_notification_type` | CHECK | `type IN (<the 14 types above>)` |
| `ck_notification_link_resource_type` | CHECK | `link_resource_type IS NULL OR link_resource_type IN ('SELLER_APPLICATION','INBOUND_SHIPMENT','QUARANTINE_LOT','PRODUCT','FULFILLMENT_ORDER','TASK')` |
| `ck_notification_audience_type` | CHECK | `audience_type IN ('USER','SELLER','ROLE','WAREHOUSE_ROLE')` |
| `ck_notification_audience_role` | CHECK | `audience_role IS NULL OR audience_role IN ('ADMIN','WAREHOUSE_MANAGER','WAREHOUSE_WORKER','SELLER')` |
| `ck_notification_audience_columns` | CHECK | Exactly the columns of the audience type are set. `USER`: only `audience_user_id`. `SELLER`: only `audience_seller_id`. `ROLE`: only `audience_role`. `WAREHOUSE_ROLE`: `audience_role` and `audience_warehouse_id`, with `audience_role <> 'SELLER'`. |
| `ck_notification_link` | CHECK | `(link_resource_type IS NULL) = (link_resource_id IS NULL)` |

**Indexes**

| Index | Columns | Serves |
|---|---|---|
| `pk_notification` | `(id)` | `POST /notifications/{id}/mark-read`: lookup, then the audience is checked against the caller's keys; a mismatch returns `404` |
| `uq_notification_dedup_key` | `(dedup_key)` | Idempotent insert (`ON CONFLICT DO NOTHING`) |
| `ix_notification_audience` | `(audience_key, created_at DESC, id DESC)` | `GET /notifications` (`WHERE audience_key = ANY(:keys) ORDER BY created_at DESC`), `unread-count`, `mark-all-read` |
| `ix_notification_created_at` | `(created_at)` | 90-day purge (section 3.8) |

#### `notification_read`

| Column | Type | Null | Default | Description |
|---|---|---|---|---|
| `user_id` | `uuid` | NOT NULL | | Keycloak `sub` of the reader |
| `notification_id` | `uuid` | NOT NULL | | Notification |
| `read_at` | `timestamptz` | NOT NULL | `now()` | When the user marked it read |

| Name | Kind | Definition |
|---|---|---|
| `pk_notification_read` | PK | `(user_id, notification_id)`: one read mark per user and notification. Serves the anti-join of the list and unread-count queries. |
| `fk_notification_read_notification` | FK | `notification_id` → `notification(id)` `ON DELETE CASCADE` (own table, allowed) |
| `ix_notification_read_notification` | Index | `(notification_id)`: cascade delete during the purge |

**Queries**
- **List:** `notification n LEFT JOIN notification_read r ON r.notification_id = n.id AND r.user_id = :sub WHERE n.audience_key = ANY(:keys)`.
  - Filter `read=false` means `r.user_id IS NULL`; `read=true` means `r.user_id IS NOT NULL`.
  - The response fields `read` and `readAt` come from `r`.
- **Unread count:** the same query with `r.user_id IS NULL` and `COUNT(*)`. It is bounded by the 90-day retention.
- **Mark read:** `INSERT ... ON CONFLICT DO NOTHING`, which is naturally idempotent.
- **Mark all read:** `INSERT INTO notification_read SELECT :sub, n.id, now() FROM notification n WHERE n.audience_key = ANY(:keys) ON CONFLICT DO NOTHING`. Notifications committed after the statement stay unread.
- Read state is per user. When one user of a seller marks a seller notification read, it stays unread for the seller's other users.
- Because of the 90-day retention, a new Admin or manager sees at most 90 days of earlier role-addressed notifications as unread.

### 3.6 `scheduled_reminder`

Delayed notification. v1 has one type, `QUARANTINE_DECISION`:
- created on `QuarantineLotCreated`;
- cancelled by `QuarantineDispositionDecided`;
- otherwise sent once after 14 days.

| Column | Type | Null | Default | Description |
|---|---|---|---|---|
| `id` | `uuid` | NOT NULL | (application, UUIDv7) | Reminder ID |
| `reminder_type` | `varchar(50)` | NOT NULL | | `QUARANTINE_DECISION` |
| `subject_type` | `varchar(50)` | NOT NULL | | `QUARANTINE_LOT` |
| `subject_id` | `uuid` | NOT NULL | | `lotId` (inventory-service; ID only) |
| `seller_id` | `uuid` | NOT NULL | | The lot's seller (recipient: audience `SELLER`) |
| `due_at` | `timestamptz` | NOT NULL | | Lot `createdAt` + 14 days (`activity.reminders.quarantine-decision-delay`, default `P14D`). Measured from the business time, not the processing time. |
| `status` | `varchar(20)` | NOT NULL | `'PENDING'` | `PENDING`, `SENT`, `CANCELLED` (section 5.1) |
| `payload` | `jsonb` | NOT NULL | `'{}'::jsonb` | Seller-safe values for the text: `lotNumber`, `sku`, `quantity`, `sourceShipmentNumber`. **No warehouse or location data.** |
| `created_by_event_id` | `uuid` | NULL | | `QuarantineLotCreated` event ID (NULL for a cancellation tombstone) |
| `cancelled_by_event_id` | `uuid` | NULL | | `QuarantineDispositionDecided` event ID |
| `notification_id` | `uuid` | NULL | | The sent notification (set to NULL when that notification is purged) |
| `sent_at` | `timestamptz` | NULL | | When it was sent |
| `cancelled_at` | `timestamptz` | NULL | | When it was cancelled |
| `created_at` | `timestamptz` | NOT NULL | `now()` | |
| `updated_at` | `timestamptz` | NOT NULL | `now()` | Set by the application on every change |
| `version` | `bigint` | NOT NULL | `0` | Optimistic lock (JPA `@Version`) between the scheduler and the cancel handler |

**Keys and constraints**

| Name | Kind | Definition |
|---|---|---|
| `pk_scheduled_reminder` | PK | `(id)` |
| `uq_scheduled_reminder_subject` | UNIQUE | `(reminder_type, subject_id)`: one reminder per lot ("once") |
| `fk_scheduled_reminder_notification` | FK | `notification_id` → `notification(id)` `ON DELETE SET NULL` |
| `ck_scheduled_reminder_status` | CHECK | `status IN ('PENDING','SENT','CANCELLED')` |
| `ck_scheduled_reminder_type` | CHECK | `reminder_type IN ('QUARANTINE_DECISION')` (extend by migration) |
| `ck_scheduled_reminder_subject_type` | CHECK | `subject_type IN ('QUARANTINE_LOT')` |
| `ck_scheduled_reminder_sent` | CHECK | `status <> 'SENT' OR sent_at IS NOT NULL` |
| `ck_scheduled_reminder_cancelled` | CHECK | `status <> 'CANCELLED' OR cancelled_at IS NOT NULL` |

**Indexes**

| Index | Columns | Serves |
|---|---|---|
| `uq_scheduled_reminder_subject` | `(reminder_type, subject_id)` | Cancel on `QuarantineDispositionDecided`; idempotent creation |
| `ix_scheduled_reminder_due` | `(due_at) WHERE status = 'PENDING'` | Scheduler: `SELECT ... WHERE status = 'PENDING' AND due_at <= now() ORDER BY due_at LIMIT :batch FOR UPDATE SKIP LOCKED` |
| `ix_scheduled_reminder_finished` | `(updated_at) WHERE status <> 'PENDING'` | 90-day purge of finished reminders |
| `ix_scheduled_reminder_notification` | `(notification_id) WHERE notification_id IS NOT NULL` | `ON DELETE SET NULL` while notifications are purged |

**Processing rules**
- **Scheduler:** runs e.g. every minute; `SKIP LOCKED` makes several instances safe.
  - In one transaction per reminder, it inserts the `QUARANTINE_DECISION_REMINDER` notification (`dedup_key = REMINDER:<id>`) and sets `SENT`, `sent_at` and `notification_id`.
  - Overdue reminders (for example after downtime) are sent at the next run.
- **Cancel:** `UPDATE ... SET status = 'CANCELLED' WHERE reminder_type = 'QUARANTINE_DECISION' AND subject_id = :lotId AND status = 'PENDING'`.
  - The row lock serializes it with the scheduler, so a reminder is either sent or cancelled, never both.
  - A decision that arrives after the reminder was sent changes nothing.
- **Decision before creation:** this should not happen, because both events share the key `lotId`, but it is possible with a dead-letter replay. The handler then inserts a `CANCELLED` tombstone row, so a later `QuarantineLotCreated` does not schedule a reminder (`ON CONFLICT DO NOTHING`).

### 3.7 `processed_event` (inbox; canonical shape of ADR-0018 6.2)

| Column | Type | Null | Default | Description |
|---|---|---|---|---|
| `event_id` | `uuid` | NOT NULL | | PK; CloudEvents `id` of the consumed event |
| `event_type` | `varchar(200)` | NOT NULL | | CloudEvents `type` |
| `topic` | `varchar(200)` | NOT NULL | | Kafka topic |
| `processed_at` | `timestamptz` | NOT NULL | `now()` | Processing time |

| Name | Kind | Definition |
|---|---|---|
| `pk_processed_event` | PK | `(event_id)` |
| `ix_processed_event_processed_at` | Index | `(processed_at)`: 30-day purge |

- Inserted with `INSERT ... ON CONFLICT DO NOTHING` **in the same transaction** as the audit entry, notification or reminder change. Zero rows inserted means a duplicate, which is skipped.
- Events that activity ignores are acknowledged without a row, for example `TaskStarted`, `InboundShipmentSubmitted`, `LowStockResolved`, and `InboundShipmentReceived` without a discrepancy.
- Rows are deleted after **30 days** (ADR-0018). Permanent protection against late duplicates comes from `uq_audit_entry_event_id`, `uq_notification_dedup_key` and `uq_scheduled_reminder_subject`.

### 3.8 Retention jobs

| Job | Schedule | Statement (idea) | Rule |
|---|---|---|---|
| Notification purge | Daily | `DELETE FROM notification WHERE created_at < now() - interval '90 days'`, in batches | Product owner: notifications are kept 90 days. Read marks go by cascade; `scheduled_reminder.notification_id` is set to NULL. |
| Reminder purge | Daily | `DELETE FROM scheduled_reminder WHERE status <> 'PENDING' AND updated_at < now() - interval '90 days'` | Finished (sent or cancelled) reminders are kept 90 days. Pending reminders are never purged. |
| Inbox purge | Daily | `DELETE FROM processed_event WHERE processed_at < now() - interval '30 days'` | ADR-0018 6.2 |
| Audit | None | | Kept indefinitely (ADR-0015); deletion is impossible for the app role (section 3.2) |

Retention periods are configuration properties with these defaults. The jobs run as `activity_app`.

## 4. Consumed topics

| Topic | Event types used |
|---|---|
| `audit.events` | `audit.AuditRecorded.v1` |
| `seller.seller-application.events` | `SellerApplicationSubmitted`, `SellerApplicationApproved`, `SellerApplicationRejected` |
| `inbound.inbound-shipment.events` | `InboundShipmentReceived` (only with `hasDiscrepancy`), `InboundShipmentCompleted` |
| `inventory.stock.events` | `StockAdjusted`, `LowStockDetected` |
| `inventory.quarantine-lot.events` | `QuarantineLotCreated`, `QuarantineDispositionDecided`, `QuarantineLotDisposed` |
| `fulfillment.fulfillment-order.events` | `FulfillmentOrderPutOnHold`, `FulfillmentOrderShipped` |
| `warehouse.task.events` | `TaskCreated`, `TaskAssigned`, `TaskUnassigned` |

## 5. State machines

### 5.1 `scheduled_reminder.status`

```mermaid
stateDiagram-v2
    [*] --> PENDING: QuarantineLotCreated (due_at = createdAt + 14 days)
    [*] --> CANCELLED: QuarantineDispositionDecided before the reminder exists (tombstone)
    PENDING --> SENT: scheduler, due_at reached (notification created)
    PENDING --> CANCELLED: QuarantineDispositionDecided
    SENT --> [*]: purged 90 days later
    CANCELLED --> [*]: purged 90 days later
```

| From | To | Trigger |
|---|---|---|
| (none) | `PENDING` | `QuarantineLotCreated` |
| (none) | `CANCELLED` | `QuarantineDispositionDecided` for an unknown lot |
| `PENDING` | `SENT` | Scheduler |
| `PENDING` | `CANCELLED` | `QuarantineDispositionDecided` |

`SENT` and `CANCELLED` are final. Any other transition is a no-op (no error), because handlers must be safe to repeat.

### 5.2 Notification read state (per user)

There is no status column: the state is derived from whether a `notification_read` row exists for `(user_id, notification_id)`.

```mermaid
stateDiagram-v2
    [*] --> UNREAD: notification created for an audience the user belongs to
    UNREAD --> READ: mark-read / mark-all-read
    READ --> READ: mark-read again (idempotent)
    READ --> [*]: purged after 90 days
    UNREAD --> [*]: purged after 90 days
```

There is no "mark unread" in v1.

### 5.3 `audit_entry`

There is no state: rows are inserted once and never change (section 3.2).

## 6. Audit fields and optimistic locking

| Table | Fields | Optimistic lock |
|---|---|---|
| `audit_entry` | `occurred_at` (business), `recorded_at` (ingestion), `actor_id` / `actor_roles` (author) | Not needed (immutable) |
| `notification` | `occurred_at`, `created_at`, `source_event_id`, `source_event_type` | Not needed (immutable) |
| `notification_read` | `read_at` | Not needed (insert-only; a PK conflict is a no-op) |
| `scheduled_reminder` | `created_at`, `updated_at`, `created_by_event_id`, `cancelled_by_event_id`, `sent_at`, `cancelled_at` | `version bigint` |
| `processed_event` | `processed_at` | Not needed |

`created_by`/`updated_by` columns are not used. Every write comes from an event or a job (a system action, which would be `NULL` per ADR-0018 decision 2). The only user-driven write (`notification_read`) carries the user in its key.

## 7. References to other services' data (IDs only, no FKs)

| Column | Owner |
|---|---|
| `audit_entry.seller_id`, `notification.audience_seller_id`, `scheduled_reminder.seller_id` | seller-service |
| `audit_entry.warehouse_id`, `notification.audience_warehouse_id` | warehouse-service |
| `notification.audience_user_id`, `notification_read.user_id` | Keycloak (`sub`, `uuid`) |
| `audit_entry.actor_id` | Keycloak (`sub`) or `system:<service>` |
| `audit_entry.resource_id` | The producing service (`event_source`) |
| `notification.link_resource_id` | seller (application), inbound (shipment), inventory (lot), catalog (product), fulfillment (order), warehouse (task) |
| `scheduled_reminder.subject_id` | inventory-service (quarantine lot) |

Deactivated or deleted referenced objects never invalidate rows:
- Audit entries stay as they are (ADR-0015; ADR-0017 B2: accounts are never deleted).
- A notification link may lead to a `404`, which the UI shows as "no longer available".

## 8. Traceability: API and events to tables

| API / event / job | Tables | Notes |
|---|---|---|
| `GET /api/v1/audit-entries` | `audit_entry` | `seller_id` + allowlist (`action = ANY(...)`); `ix_audit_entry_seller`, `ix_audit_entry_resource`; seller-safe columns only |
| `GET /api/v1/ops/audit-entries` | `audit_entry` | Manager scope via `ix_audit_entry_warehouse`; filters via `ix_audit_entry_actor`, `ix_audit_entry_seller`, `ix_audit_entry_resource`, `ix_audit_entry_occurred_at`; exact counts |
| `GET /api/v1/ops/audit-entries/{entryId}` | `audit_entry` | PK; scope check, `404` outside the scope |
| `GET /api/v1/notifications` | `notification`, `notification_read` | `ix_notification_audience` plus anti-join on `pk_notification_read`; filter `read` |
| `GET /api/v1/notifications/unread-count` | `notification`, `notification_read` | Same query with `COUNT(*)` |
| `POST /api/v1/notifications/{id}/mark-read` | `notification` (visibility check), `notification_read` (insert) | `404` if not addressed to the caller |
| `POST /api/v1/notifications/mark-all-read` | `notification`, `notification_read` | Bulk insert, `ON CONFLICT DO NOTHING` |
| `audit.AuditRecorded.v1` | `audit_entry`, `processed_event` | `ON CONFLICT (event_id) DO NOTHING`; system actors stored as `system:<service>` / `{SYSTEM}` |
| `SellerApplicationSubmitted` | `notification` (`ROLE ADMIN`), `processed_event` | |
| `SellerApplicationApproved` / `Rejected` | `notification` (`USER`), `processed_event` | |
| `InboundShipmentReceived` (`hasDiscrepancy`) | `notification` (`SELLER`), `processed_event` | Ignored without a discrepancy |
| `InboundShipmentCompleted` | `notification` (`SELLER`), `processed_event` | |
| `QuarantineLotCreated` | `notification` (`SELLER`), `scheduled_reminder` (`PENDING`), `processed_event` | One transaction |
| `QuarantineDispositionDecided` | `scheduled_reminder` (`CANCELLED`), `processed_event` | No notification |
| `QuarantineLotDisposed` | `notification` (`SELLER`), `processed_event` | |
| `LowStockDetected` | `notification` (`SELLER`), `processed_event` | |
| `StockAdjusted` | `notification` (`SELLER`), `processed_event` | Text without warehouse or location |
| `FulfillmentOrderPutOnHold` | `notification` (`SELLER`), `processed_event` | |
| `FulfillmentOrderShipped` | `notification` (`SELLER`), `processed_event` | Carrier and tracking number in `body` |
| `TaskCreated` (assignee set) | `notification` (`USER assigneeUserId`, `TASK_ASSIGNED`), `processed_event` | |
| `TaskCreated` (`UNASSIGNED`) | `notification` (`WAREHOUSE_ROLE` managers, `TASK_WITHOUT_WORKER`), `processed_event` | |
| `TaskAssigned` | `notification` (`USER` new assignee), `processed_event` | |
| `TaskUnassigned` | `notification` (`WAREHOUSE_ROLE` managers), `processed_event` | |
| 14-day reminder (scheduler) | `scheduled_reminder` → `notification` | `ix_scheduled_reminder_due` |
| Retention jobs | `notification`, `notification_read`, `scheduled_reminder`, `processed_event` | Section 3.8 |

## 9. Mismatches with the service definition

- **Resolved:**
  - `TaskCreated` with an assignee now notifies the assignee.
  - `TaskLeftUnassigned` was removed from the service map.
  - The allowlist, the retention rules and the system actor are in the service definition.
- **Remaining note (no change needed):** the service definition says the service "holds no read models". That is true for recipients. `scheduled_reminder.payload` keeps a small seller-safe lot snapshot for the reminder text; it is written once and not kept in sync.

## 10. Open questions

None. The phase 3 questions were answered as follows:

| Former question | Answer |
|---|---|
| Seller-visible audit entries | Configurable action allowlist (product owner); configuration property, applied at query time (3.3) |
| Notification retention | Notifications, read marks and finished reminders purged after 90 days; audit kept indefinitely (product owner; 3.8) |
| Owner vs. app role | ADR-0018 decision 7: `activity_owner` / `activity_app`; no UPDATE/DELETE/TRUNCATE on `audit_entry` for the app role, in addition to the triggers (3.2) |
| Page totals | Exact counts accepted for v1 (3.4) |
| Inbox retention | 30 days, canonical `processed_event` (ADR-0018 6.2) |
| User ID types | `sub` columns are `uuid`; only `audit_entry.actor_id` is `text` (ADR-0018 decisions 1 and 2) |
