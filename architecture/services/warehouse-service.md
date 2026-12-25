# warehouse-service

Describes the physical warehouses (warehouses and locations) and their staff (accounts, warehouse membership, absences), provisions staff in Keycloak, and runs the **task queue with automatic assignment**.

| Item | Value |
|---|---|
| Base package | `com.wfp.warehouse` |
| Host port (IDE) | 8084 |
| Database / roles | `warehouse`; roles `warehouse_owner` (migrations) and `warehouse_app` (runtime) (ADR-0018) |
| Keycloak clients | `warehouse-service` (confidential, client credentials, realm role `SERVICE`) for service-to-service calls; `warehouse-provisioning` (confidential, client credentials) for Keycloak user provisioning. The provisioning client may create/update/enable/disable users, log out sessions, set `warehouse_ids` and the marker attribute, and map **only** `WAREHOUSE_WORKER` / `WAREHOUSE_MANAGER` (ADR-0017 B1) |
| Public path prefixes | `/api/v1/warehouses`, `/api/v1/locations`, `/api/v1/staff-members`, `/api/v1/tasks` |

Roles: Worker = `WAREHOUSE_WORKER`, Manager = `WAREHOUSE_MANAGER`, Admin = `ADMIN`. **Sellers have no access** to any endpoint of this service (`403`). For its own authorization and assignment decisions this service uses its **own membership data** (always current, ADR-0017 A5); other services use the `warehouse_ids` claim.

## Responsibilities

- **Warehouses:** create and maintain warehouses (code, name, shipping address, time zone, start-of-day time with default 06:00, active).
  - Exactly one active warehouse is marked **default for inbound** (v1 rule for assigning inbound shipments). The **first warehouse created** becomes the default automatically.
  - Warehouses can be deactivated (not the default) and reactivated. A deactivated warehouse:
    - accepts no new locations, members or task assignments;
    - is skipped by the start-of-day job;
    - keeps its existing data.
- **Locations:** zones/bins per warehouse with a type (`RECEIVING`, `STORAGE`, `QUARANTINE`, `PACKING`, `SHIPPING`) and active flag. They can be deactivated and reactivated. A location that still holds stock cannot be deactivated (asked synchronously from inventory-service; phase-4 decision PO-5).
- **Staff members** (ADR-0017 B): Admin creates worker and manager accounts (first name, last name, username, e-mail, role, warehouses), changes role and warehouse membership, and deactivates/reactivates them.
  - **Creation** calls Keycloak synchronously: record `PROVISIONING` first; then create the user with the marker attribute (staff member ID), role, `warehouse_ids` and a one-time temporary password; then set status `ACTIVE`.
  - A username clash with an unlinked account returns `409 USERNAME_TAKEN`; an e-mail clash returns `409 EMAIL_TAKEN`.
  - An **idempotent replay** of the create request (same Idempotency-Key) returns the stored response **without the password**; the Admin uses reset-password.
  - **Retry-provisioning** of a failed creation generates and returns a **new** one-time password.
  - A `PROVISIONING` record can be corrected (username, names, e-mail) or deactivated.
  - **Later changes** commit a desired-state sync job in the same transaction; a background worker pushes it with retries.
  - **Deactivation** disables the Keycloak user and revokes its sessions. Accounts are never deleted. Admin accounts are not managed here.
- **Absences:** managers (and admins) record absence periods (date ranges, warehouse-local dates) per staff member. This is the availability model for assignment.
- **Tasks:** create, auto-assign, start, complete and cancel tasks of types `RECEIVING`, `INSPECTION`, `PUT_AWAY`, `PICKING`, `PACKING`, `DISPOSAL`, driven by events of inbound, fulfillment and inventory. Managers reassign tasks manually.
- **Start-of-day job** per warehouse (at its start-of-day time, warehouse time zone): reassign `ASSIGNED` (not started) tasks of workers absent today, then try to assign all `UNASSIGNED` tasks.

### Assignment rule

1. **Candidates:** staff members with role `WAREHOUSE_WORKER`, status `ACTIVE`, member of the task's (active) warehouse, and without an absence covering today's warehouse-local date.
2. **Choice:** the candidate with the fewest open tasks (`ASSIGNED` + `IN_PROGRESS`), counted **across all of the worker's warehouses**. Tie: the candidate whose last assignment is the oldest.
3. **No candidate:** the task stays `UNASSIGNED`, is visible to the warehouse's managers, and an event notifies them.
4. **Triggers:**
   - task creation;
   - the start-of-day job;
   - recording an absence that covers today (that worker's `ASSIGNED` tasks are reassigned immediately);
   - deactivating a worker or removing them from the warehouse (their `ASSIGNED` tasks are reassigned immediately);
   - `UNASSIGNED` tasks of a warehouse are retried when a worker is reactivated, a membership in that warehouse is added, an absence is removed, or a member's role changes from Manager to Worker.
5. `IN_PROGRESS` tasks are never moved automatically. A manager can reassign any task of their warehouses to any active staff member of that warehouse (worker or manager, including themselves), at any time. A manually reassigned `IN_PROGRESS` task **stays `IN_PROGRESS`**.

## Not responsible for

- The business result of the work: receipt, inspection, put away (inbound); pick, pack, ship (fulfillment); disposal (inventory). Tasks are **completed by the result events**, not by a "complete" call.
- Stock per location (inventory).
- Seller accounts (seller-service), Admin accounts (Keycloak).

## Owned aggregates

| Aggregate | Description |
|---|---|
| Warehouse | Code, name, shipping address, time zone, start-of-day time, default-for-inbound flag, active. |
| Location | Code, type, warehouse, active. |
| Staff member | Keycloak user ID (= token `sub`), username, first name, last name, e-mail, role (worker or manager), warehouse memberships, status (`PROVISIONING`, `ACTIVE`, `INACTIVE`), Keycloak sync status. |
| Staff absence | Staff member, from date, to date (inclusive), optional note. |
| Task | Type, warehouse, source (`INBOUND_SHIPMENT`, `FULFILLMENT_ORDER`, `QUARANTINE_LOT` + ID + human number), seller, status (`UNASSIGNED`, `ASSIGNED`, `IN_PROGRESS`, `COMPLETED`, `CANCELLED`), assignee, assignment history (who, when, why), start/completion time and actor. |

## REST API

Warehouse scope: Managers and Workers only see warehouses, locations, staff and tasks of warehouses they belong to (`404` / empty page otherwise). Admin is unrestricted. An `INACTIVE` staff member has no scope even while their token is still valid (empty results, `403` on writes).

### Warehouses and locations

| Method | Path | Description | Roles |
|---|---|---|---|
| GET | `/api/v1/warehouses` | List warehouses | Worker, Manager (own), Admin |
| POST | `/api/v1/warehouses` | Create warehouse (the first one becomes default-for-inbound) | Admin |
| GET | `/api/v1/warehouses/{warehouseId}` | Details | Worker, Manager (own), Admin |
| PUT | `/api/v1/warehouses/{warehouseId}` | Update name, address, time zone, start-of-day time | Admin |
| POST | `/api/v1/warehouses/{warehouseId}/deactivate` | Deactivate (not allowed for the default-for-inbound warehouse): blocks new locations, members and assignments | Admin |
| POST | `/api/v1/warehouses/{warehouseId}/reactivate` | Reactivate | Admin |
| POST | `/api/v1/warehouses/{warehouseId}/make-default-for-inbound` | Make this the inbound default (the previous default loses the flag) | Admin |
| GET | `/api/v1/locations` | List, filter `warehouseId`, `type`, `q`, `active` | Worker, Manager, Admin |
| POST | `/api/v1/locations` | Create location in a warehouse in scope | Manager, Admin |
| GET | `/api/v1/locations/{locationId}` | Details | Worker, Manager, Admin |
| PUT | `/api/v1/locations/{locationId}` | Update code/type. A **type** change is allowed only if the location holds no stock: warehouse-service asks inventory-service (`GET /internal/v1/locations/{locationId}/occupancy`, caller's token forwarded); occupied → `409 LOCATION_NOT_EMPTY`, inventory unavailable → `503 SERVICE_UNAVAILABLE`. A code-only change needs no check (phase-4 decision TL-26) | Manager, Admin |
| POST | `/api/v1/locations/{locationId}/deactivate` | Deactivate: no new put away, quarantine placement or reservation. Only if the location holds no stock: warehouse-service asks inventory-service (`GET /internal/v1/locations/{locationId}/occupancy`, caller's token forwarded); occupied → `409 LOCATION_NOT_EMPTY`, inventory unavailable → `503 SERVICE_UNAVAILABLE` | Manager, Admin |
| POST | `/api/v1/locations/{locationId}/reactivate` | Reactivate | Manager, Admin |

### Staff members and absences

| Method | Path | Description | Roles |
|---|---|---|---|
| GET | `/api/v1/staff-members` | List, filter `role`, `warehouseId`, `status`, `q`, `userId` (repeatable, at most 50; unknown or out-of-scope IDs are left out); items carry the user ID (`keycloakUserId`) | Manager (members of own warehouses), Admin |
| POST | `/api/v1/staff-members` | Create worker/manager account (first/last name, username, e-mail, role, warehouses). Response contains a **one-time temporary password**, shown once; Keycloak forces a change at first login (ADR-0017 B3). An idempotent replay never returns the password. `503` if Keycloak fails (record stays `PROVISIONING`); `409 USERNAME_TAKEN` / `409 EMAIL_TAKEN` | Admin |
| GET | `/api/v1/staff-members/me` | Own profile and warehouses | Worker, Manager |
| GET | `/api/v1/staff-members/{staffMemberId}` | Details incl. Keycloak sync status | Manager (own warehouses), Admin |
| PUT | `/api/v1/staff-members/{staffMemberId}` | Update first/last name, e-mail, role; username only while `PROVISIONING` | Admin |
| PUT | `/api/v1/staff-members/{staffMemberId}/warehouses` | Replace warehouse membership (at least one warehouse) | Admin only |
| POST | `/api/v1/staff-members/{staffMemberId}/deactivate` | Deactivate, also from `PROVISIONING` (Keycloak disabled + sessions revoked via sync; unstarted tasks reassigned) | Admin |
| POST | `/api/v1/staff-members/{staffMemberId}/reactivate` | Reactivate | Admin |
| POST | `/api/v1/staff-members/{staffMemberId}/reset-password` | New one-time temporary password, shown once, change forced at next login; revokes existing sessions. Not for `INACTIVE` members (`409 INVALID_STATE_TRANSITION`) | Admin |
| POST | `/api/v1/staff-members/{staffMemberId}/retry-provisioning` | Retry a pending creation (returns a **new** one-time password) or re-push the sync in any sync status, including a repair of a `SYNCED` member (no password). Audited | Admin |
| GET | `/api/v1/staff-members/{staffMemberId}/absences` | List absences, filter `from`/`to` | Worker (self), Manager (own warehouses), Admin |
| POST | `/api/v1/staff-members/{staffMemberId}/absences` | Record absence (date range) | Manager (own warehouses), Admin |
| DELETE | `/api/v1/staff-members/{staffMemberId}/absences/{absenceId}` | Remove a future or current absence | Manager (own warehouses), Admin |

### Tasks

| Method | Path | Description | Roles |
|---|---|---|---|
| GET | `/api/v1/tasks` | Worker: **only tasks assigned to them**. Manager: all tasks of own warehouses incl. `UNASSIGNED`. Admin: all. Filters `status`, `type`, `warehouseId`, `assigneeId`, `sourceType`, `sourceId` | Worker, Manager, Admin |
| GET | `/api/v1/tasks/{taskId}` | Details incl. source context and assignment history (a worker only for own tasks) | Worker, Manager, Admin |
| POST | `/api/v1/tasks/{taskId}/start` | Start an `ASSIGNED` task (from then on never auto-reassigned) | Worker/Manager who is the assignee |
| POST | `/api/v1/tasks/{taskId}/assign` | Assign or reassign to an active staff member of the task's (active) warehouse (`version` required). An `IN_PROGRESS` task stays `IN_PROGRESS` | Manager (own warehouses), Admin |

No "complete" or "cancel" endpoint: tasks complete or cancel through the domain events listed below.

### Internal API

| Method | Path | Description | Caller |
|---|---|---|---|
| GET | `/internal/v1/warehouses` | Paginated warehouse snapshots (backfill). Requires role `SERVICE` | inbound, inventory |
| GET | `/internal/v1/locations` | Paginated location snapshots (backfill). Requires role `SERVICE` | inbound, inventory |

## Events

Published (details in [`events.md`](events.md)):

| Topic | Events |
|---|---|
| `warehouse.warehouse.events` | `WarehouseCreated`, `WarehouseUpdated` (also on reactivation), `WarehouseDeactivated` |
| `warehouse.location.events` | `LocationCreated`, `LocationUpdated` (also on reactivation), `LocationDeactivated` |
| `warehouse.task.events` | `TaskCreated`, `TaskAssigned`, `TaskUnassigned`, `TaskStarted`, `TaskCompleted`, `TaskCancelled` |

Staff membership is **not** published as domain events in v1 (other services use the token claim, ADR-0017 A1). Staff changes are audited.

Consumed (task lifecycle):

| Event | From | Reaction |
|---|---|---|
| `InboundShipmentSubmitted` | inbound | Create `RECEIVING` task |
| `InboundShipmentReceived` | inbound | Complete `RECEIVING`; create `INSPECTION` |
| `InboundShipmentInspected` | inbound | Complete `INSPECTION`; create `PUT_AWAY` if anything was accepted |
| `InboundShipmentCompleted` | inbound | Complete `PUT_AWAY` |
| `InboundShipmentCancelled` | inbound | Cancel open tasks of the shipment |
| `FulfillmentOrderReadyForPicking` | fulfillment | Create `PICKING` task (standard and return-to-seller orders) |
| `FulfillmentOrderPicked` | fulfillment | Complete `PICKING`; create `PACKING` |
| `FulfillmentOrderPacked` | fulfillment | Complete `PACKING` |
| `FulfillmentOrderCancelled` | fulfillment | Cancel open tasks of the order |
| `QuarantineDispositionDecided` (decision `DISPOSE`) | inventory | Create `DISPOSAL` task |
| `QuarantineLotDisposed` | inventory | Complete `DISPOSAL` |

A result event for a task that is not yet started completes it anyway. The completing actor is taken from the event.

## Dependencies

| Type | Target | Purpose |
|---|---|---|
| Sync outgoing | Keycloak Admin API | Staff user provisioning and desired-state sync (linked users only) |
| Sync outgoing | inventory `GET /internal/v1/locations/{locationId}/occupancy` | Location deactivation and location type change: refuse if the location holds stock (`409 LOCATION_NOT_EMPTY`) |
| Sync incoming | none (only backfill endpoints) | — |
| Async consumers | inbound, inventory (warehouse/location read models); fulfillment (`TaskStarted` for picking); activity (task notifications) | — |

Read models: **task source context** (number, seller, short line summary) taken from the events that create tasks.

## Critical actions (audit)

`WAREHOUSE_CREATED`, `WAREHOUSE_UPDATED`, `WAREHOUSE_DEACTIVATED`, `WAREHOUSE_REACTIVATED`, `DEFAULT_INBOUND_WAREHOUSE_CHANGED`, `LOCATION_CREATED`, `LOCATION_UPDATED`, `LOCATION_DEACTIVATED`, `LOCATION_REACTIVATED`, `STAFF_MEMBER_CREATED`, `STAFF_MEMBER_UPDATED`, `STAFF_ROLE_CHANGED`, `STAFF_MEMBERSHIP_CHANGED`, `STAFF_MEMBER_DEACTIVATED`, `STAFF_MEMBER_REACTIVATED`, `STAFF_PASSWORD_RESET`, `STAFF_PROVISIONING_RETRIED` (Admin sync retry), `STAFF_ABSENCE_RECORDED`, `STAFF_ABSENCE_REMOVED`, `STAFF_KEYCLOAK_SYNC_FAILED` (after retries exhausted, system actor), `TASK_REASSIGNED` (manual). Automatic assignments are visible in the task history and events, not audited individually.

## Domain error codes

`DUPLICATE_WAREHOUSE_CODE` (`409`), `DUPLICATE_LOCATION_CODE` (`409`), `DEFAULT_WAREHOUSE_REQUIRED` (`422`), `WAREHOUSE_INACTIVE` (`422`), `LOCATION_NOT_EMPTY` (`409`), `USERNAME_TAKEN` (`409`), `EMAIL_TAKEN` (`409`), `IDENTITY_PROVIDER_UNAVAILABLE` (`503`), `ASSIGNEE_NOT_IN_WAREHOUSE` (`422`), `ASSIGNEE_INACTIVE` (`422`), `TASK_NOT_ASSIGNED_TO_CALLER` (`422`), `TASK_ALREADY_STARTED` (`409`), `ABSENCE_OVERLAPS` (`409`).

## Notes

- The temporary password is never stored or logged (ADR-0017 B3a).
- Task assignment controls what a worker sees, but it is **not a lock**: the executing services enforce only the warehouse boundary. Task events still carry `assigneeUserId`, `sourceType` and `sourceId` in case a lock is wanted later.
- Only workers are assigned automatically. A manager can assign tasks to any active staff member of the warehouse, including themselves.
- Start-of-day time defaults to 06:00 warehouse-local and can be configured per warehouse.
