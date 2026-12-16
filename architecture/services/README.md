# Service Map

- **Status:** Phase 2. The service map (2a) was reviewed by the product owner; boundary decisions and answers are applied below. Per-service definitions and the event catalog (2b) are in this folder.
- **Binding inputs:** ADR-0004 (decomposition, about 8 backend services), ADR-0005 (REST + Kafka), ADR-0006 (outbox/inbox, CloudEvents), ADR-0007 (database per service), ADR-0008 (Keycloak, roles, tenancy), ADR-0011 (attachments), ADR-0015 (audit), **ADR-0017** (warehouse-scoped staff via `warehouse_ids` claim, staff provisioning, warehouses invisible to sellers), [`api-conventions.md`](../api-conventions.md).

| Document | Contents |
|---|---|
| [`seller-service.md`](seller-service.md) | Seller applications, approval, seller profile |
| [`catalog-service.md`](catalog-service.md) | Products |
| [`inbound-service.md`](inbound-service.md) | Inbound shipments: receiving, inspection, put away |
| [`warehouse-service.md`](warehouse-service.md) | Warehouses, locations, staff accounts and membership, absences, task queue and auto-assignment |
| [`inventory-service.md`](inventory-service.md) | Stock, serialized units, reservations, warehouse selection, quarantine lots, adjustments, low stock |
| [`fulfillment-service.md`](fulfillment-service.md) | Fulfillment orders (standard and return-to-seller): picking, packing, shipping |
| [`attachment-service.md`](attachment-service.md) | Photos and PDFs |
| [`activity-service.md`](activity-service.md) | Audit log and in-app notifications |
| [`events.md`](events.md) | Event catalog |

---

## 1. Services

Eight backend services plus the gateway (no business logic). This uses the full budget of ADR-0004 / ADR-0014.

| # | Service | Responsibility (one sentence) | Owns | Does NOT own | Public path prefixes | Host port |
|---|---|---|---|---|---|---|
| 1 | **seller-service** | Onboards sellers (application, admin approval or rejection, reapplication) and keeps the seller profile, provisioning approved sellers in Keycloak. | Seller application, Seller | Credentials and tokens (Keycloak); staff accounts (warehouse-service) | `/api/v1/seller-applications`, `/api/v1/sellers` | 8081 |
| 2 | **catalog-service** | Manages each seller's products (SKU, name, dimensions, weight, tracking mode, active/inactive). | Product | Stock, thresholds (inventory) | `/api/v1/products` | 8082 |
| 3 | **inbound-service** | Runs the inbound shipment from the seller's announcement through receiving, inspection (with unit barcodes and photos) and put away, and assigns the receiving warehouse. | Inbound shipment | Stock after put away, quarantine lots (inventory); tasks (warehouse); files (attachment) | `/api/v1/inbound-shipments`, `/api/v1/ops/inbound-shipments` | 8083 |
| 4 | **warehouse-service** | Describes the physical warehouses and their staff (accounts, warehouse membership, absences), provisions staff in Keycloak, and runs the task queue with automatic assignment. | Warehouse, Location, Staff member, Staff absence, Task | Results of the work (inbound, fulfillment, inventory); stock (inventory); Admin accounts (Keycloak) | `/api/v1/warehouses`, `/api/v1/locations`, `/api/v1/staff-members`, `/api/v1/tasks` | 8084 |
| 5 | **inventory-service** | Is the single source of truth for stock: quantities per location, serialized units, reservations (including choosing the fulfilling warehouse), quarantine lots and the seller's disposition decision, adjustments, and low-stock detection. | Stock item, Inventory unit, Reservation, Quarantine lot, Stock adjustment, Low-stock threshold | Product master data (catalog); shipment and order records (inbound, fulfillment); locations (warehouse) | `/api/v1/stock-summaries`, `/api/v1/inventory-units`, `/api/v1/quarantine-lots`, `/api/v1/low-stock-thresholds`, `/api/v1/stock-items`, `/api/v1/stock-adjustments`, `/api/v1/ops/inventory-units`, `/api/v1/ops/quarantine-lots` | 8085 |
| 6 | **fulfillment-service** | Runs outbound orders (seller fulfillment orders and return-to-seller orders for quarantined goods) through reservation result, picking, packing and shipping with a manually entered carrier and tracking number. | Fulfillment order | Stock and reservations (inventory); tasks (warehouse) | `/api/v1/fulfillment-orders`, `/api/v1/ops/fulfillment-orders` | 8086 |
| 7 | **attachment-service** | Stores and serves photos and PDFs for any workflow and owns their metadata (ADR-0011). | Attachment | The meaning of an attachment (the referencing service keeps the `attachmentId`) | `/api/v1/attachments` | 8087 |
| 8 | **activity-service** | Records the platform-wide audit log (ADR-0015) and delivers in-app notifications (no e-mail in v1), both fed by events. | Audit entry, Notification | The actions themselves | `/api/v1/audit-entries`, `/api/v1/ops/audit-entries`, `/api/v1/notifications` | 8088 |

Gateway: host port 8080, routes by the path prefixes above (ADR-0009). `/internal/v1/**` is never routed.

### Cross-cutting access rules

- **Seller tenancy (ADR-0008):** sellers only ever see their own data; the seller ID comes from the token.
- **Warehouses are invisible to sellers (ADR-0017 Decision C, option C2):** seller-facing request and response schemas **structurally contain no warehouse data**: no warehouse ID, code or name, no location, no per-warehouse breakdown. This also covers problem details, notifications and audit views. The only exposure is the receiving warehouse's **shipping address** on an inbound shipment, as a plain address (`shipTo`). Stock for sellers is aggregated **per product**.
- **Seller view vs. staff view (path convention used in these documents):** where an aggregate is visible to sellers but staff need its warehouse data, the owning service offers two resources:
  - `/api/v1/<resource>`: the **seller view** (seller-safe schema, seller commands). Roles: `SELLER`, plus `ADMIN` for read-only support.
  - `/api/v1/ops/<resource>`: the **staff view** (full schema incl. warehouse/location, staff commands). Roles: `WAREHOUSE_WORKER`, `WAREHOUSE_MANAGER`, `ADMIN`.

  This applies to inbound shipments, fulfillment orders, inventory units, quarantine lots and audit entries. Resources without warehouse data (products, sellers, attachments, notifications) keep one shared URL. Purely staff resources (`/warehouses`, `/locations`, `/staff-members`, `/tasks`, `/stock-items`, `/stock-adjustments`) return `403` to sellers. The `ops` segment is part of `api-conventions.md` (agreed in phase 2).
- **Staff warehouse scope (ADR-0017 Decision A):** the `warehouse_ids` claim. Every staff read and write on warehouse-bound data is filtered by it; a missing or empty claim means no access; a single resource outside the scope returns `404`; a list filter outside the scope returns an empty page. `ADMIN` is unrestricted. Staff are identified by `sub`. warehouse-service (membership owner) uses its own database for assignment decisions. Membership changes reach other services within 5 minutes (accepted).
- **Audit:** every service writes `audit.AuditRecorded.v1` through its outbox for the critical actions listed in its service file (ADR-0015).

### Read models (copies of data owned elsewhere)

| Read model | Kept by | Owner | Purpose |
|---|---|---|---|
| Product summary (SKU, name, tracking mode, active, tracking-mode lock) | inbound, inventory, fulfillment | catalog | Validate lines, show SKU/name, QUANTITY vs SERIALIZED |
| Warehouse summary (code, address, time zone, default-for-inbound, active) | inbound, inventory | warehouse | Assign inbound warehouse and ship-to address; warehouse list for reservation |
| Location summary (code, type, warehouse, active) | inbound, inventory | warehouse | Validate put-away and quarantine locations; show location codes |
| Reservation allocation (locations, unit barcodes per order) | fulfillment | inventory | Pick list and pick validation without a call |
| Task source context (shipment/order/lot number, seller, warehouse, short line summary) | warehouse | inbound, fulfillment, inventory | Task cards without calls |

Seller display names are not copied: staff screens resolve them with `GET /api/v1/sellers`.

---

## 2. Service map

Solid arrows are synchronous REST calls; dashed arrows are Kafka events.

```mermaid
flowchart LR
    spa([Web SPA])
    kc[Keycloak<br/>OIDC + Admin API]
    gw[API Gateway]
    minio[(MinIO<br/>S3 API)]

    subgraph services[Backend services]
        seller[seller-service]
        catalog[catalog-service]
        inbound[inbound-service]
        warehouse[warehouse-service]
        inventory[inventory-service]
        fulfillment[fulfillment-service]
        attachment[attachment-service]
        activity[activity-service]
    end

    spa -- login --> kc
    spa -- REST /api/v1 --> gw
    gw -- routes by path --> services

    seller -- "Admin API: seller_id, SELLER role" --> kc
    warehouse -- "Admin API: staff users, roles, membership" --> kc
    inbound -- "validate attachment ids" --> attachment
    fulfillment -- "availability pre-check" --> inventory
    fulfillment -- "validate attachment ids" --> attachment
    inventory -- "validate attachment ids (damage photos)" --> attachment
    attachment -- "S3 put/get" --> minio

    catalog -. product .-> inbound
    catalog -. product .-> inventory
    catalog -. product .-> fulfillment
    inbound -. "shipment submitted (lock tracking mode)" .-> catalog
    warehouse -. "warehouse, location" .-> inbound
    warehouse -. "warehouse, location" .-> inventory
    warehouse -. "task started (picking)" .-> fulfillment
    inbound -. shipment .-> warehouse
    inbound -. shipment .-> inventory
    inbound -. "inspected (photos)" .-> attachment
    inventory -. reservation .-> fulfillment
    inventory -. "quarantine decision (return)" .-> fulfillment
    inventory -. "quarantine decision (dispose)" .-> warehouse
    fulfillment -. order .-> inventory
    fulfillment -. order .-> warehouse
    fulfillment -. "packed (photos)" .-> attachment
    inventory -. "quarantine lot created (photos)" .-> attachment
    seller & inbound & inventory & fulfillment & warehouse -. "events for notifications" .-> activity
    services -. "audit.events" .-> activity
```

### Synchronous dependencies

| Caller | Callee | Why synchronous | Used in |
|---|---|---|---|
| seller-service | Keycloak Admin API | Grant `SELLER` role and `seller_id` on approval (ADR-0008) | Approve application |
| warehouse-service | Keycloak Admin API | Create/disable staff users, set roles and warehouse membership (ADR-0017) | Staff management |
| inbound-service | attachment-service | Verify inspection photos exist and belong to the same seller | Record inspection |
| fulfillment-service | inventory-service | Immediate "not enough stock" answer: can any single warehouse ship the whole order? (read-only) | Create order |
| fulfillment-service | attachment-service | Verify packing photos | Record packing |
| inventory-service | attachment-service | Verify damage photos | `DAMAGED` stock adjustment |
| attachment-service | MinIO (S3 API) | Store / read bytes | Upload / download |

catalog, warehouse (apart from Keycloak), attachment and activity call no other domain service. inventory's only outgoing call (attachment validation) is never made inside the availability check, so no request chains two hops. No cycles, at most one call per request.

### Asynchronous dependencies (topics)

Full payloads in [`events.md`](events.md).

| Topic | Producer | Consumers |
|---|---|---|
| `seller.seller-application.events` | seller | activity |
| `catalog.product.events` | catalog | inbound, inventory, fulfillment |
| `warehouse.warehouse.events` | warehouse | inbound, inventory |
| `warehouse.location.events` | warehouse | inbound, inventory |
| `warehouse.task.events` | warehouse | fulfillment, activity |
| `inbound.inbound-shipment.events` | inbound | catalog, warehouse, inventory, attachment, activity |
| `inventory.reservation.events` | inventory | fulfillment |
| `inventory.stock.events` | inventory | activity |
| `inventory.quarantine-lot.events` | inventory | warehouse, fulfillment, attachment, activity |
| `fulfillment.fulfillment-order.events` | fulfillment | inventory, warehouse, attachment, activity |
| `audit.events` | all services | activity |

Rule used throughout: **the service that owns the business record records the result; inventory changes stock only in reaction to those facts or through its own commands (adjustment, quarantine decision, disposal); warehouse-service opens and closes tasks from the same facts.**

---

## 3. Key workflows

### (a) Seller registration and approval

```mermaid
sequenceDiagram
    actor S as Applicant
    participant KC as Keycloak
    participant SEL as seller-service
    participant ACT as activity-service
    actor A as Admin

    S->>KC: Register on Keycloak page (email, password)
    KC-->>S: Enabled account, no role, no seller_id
    S->>SEL: POST /seller-applications (company, contact, phone, country, address, tax no. optional)
    SEL-->>S: 201 PENDING
    SEL--)ACT: SellerApplicationSubmitted -> notify admins
    A->>SEL: POST /seller-applications/{id}/approve
    SEL->>SEL: one transaction: APPROVED, Seller created, Keycloak sync job, outbox
    SEL-->>A: 200 APPROVED (provisioningStatus PENDING)
    SEL->>KC: sync job (retries): set seller_id, grant SELLER, desired state
    SEL--)ACT: SellerApplicationApproved -> notify applicant
    S->>KC: token refresh / login
    KC-->>S: token with SELLER + seller_id
    Note over S,SEL: Reject: POST .../reject (reason) -> SellerApplicationRejected. The account stays enabled and role-less, so the applicant can log in and submit a new application.
```

### (b) Inbound shipment to available stock

The seller never chooses a warehouse: inbound-service assigns the warehouse marked **default for inbound** (v1) and returns its address as `shipTo`.

```mermaid
sequenceDiagram
    actor S as Seller
    actor W as Worker
    participant IN as inbound-service
    participant WH as warehouse-service
    participant ATT as attachment-service
    participant INV as inventory-service

    S->>IN: POST /inbound-shipments (lines, packages, no warehouse) [Idempotency-Key]
    IN-->>S: 201 DRAFT with shipTo address (warehouse assigned by system, not shown)
    S->>IN: POST /inbound-shipments/{id}/submit
    IN--)WH: InboundShipmentSubmitted -> RECEIVING task, auto-assigned
    W->>IN: POST /ops/inbound-shipments/{id}/receive (real counts)
    IN--)WH: InboundShipmentReceived -> complete RECEIVING, INSPECTION task
    W->>ATT: POST /attachments (photos)
    W->>IN: POST /ops/inbound-shipments/{id}/inspect (accepted/rejected per line, reasons, photos, quarantine location)
    IN->>ATT: validate attachment ids
    IN-->>W: 200 with generated unit barcodes (SERIALIZED, accepted and rejected)
    IN--)INV: InboundShipmentInspected -> quarantine lots for rejected items
    IN--)WH: InboundShipmentInspected -> complete INSPECTION, PUT_AWAY task
    W->>IN: POST /ops/inbound-shipments/{id}/put-aways (location per line/unit, can be partial)
    IN--)INV: InboundPutAwayRecorded -> onHand + available, units AVAILABLE
    IN--)WH: InboundShipmentCompleted -> complete PUT_AWAY
```

Count differences: the receipt stores expected and real counts; the seller sees the difference and is notified, and the flow continues with the real count.

### (c) Fulfillment order to shipped parcel

The seller never chooses a warehouse: **inventory chooses one warehouse that has enough available stock for the whole order** when it reserves.

```mermaid
sequenceDiagram
    actor S as Seller
    actor W as Worker
    participant FUL as fulfillment-service
    participant INV as inventory-service
    participant WH as warehouse-service

    S->>FUL: POST /fulfillment-orders (recipient, lines, no warehouse) [Idempotency-Key]
    FUL->>INV: POST /internal/v1/availability-checks
    alt no single warehouse can ship all lines
        FUL-->>S: 422 INSUFFICIENT_STOCK
    else possible
        FUL-->>S: 201 AWAITING_RESERVATION
        FUL--)INV: FulfillmentOrderCreated
        INV->>INV: choose warehouse, reserve, allocate locations/units
        INV--)FUL: InventoryReserved (warehouse, allocations)
        FUL--)WH: FulfillmentOrderReadyForPicking -> PICKING task, auto-assigned
    end
    W->>WH: POST /tasks/{id}/start
    WH--)FUL: TaskStarted -> order PICKING (seller can no longer cancel)
    W->>FUL: POST /ops/fulfillment-orders/{id}/pick
    FUL--)INV: FulfillmentOrderPicked -> onHand and reserved decrease, units PICKED
    FUL--)WH: FulfillmentOrderPicked -> complete PICKING, PACKING task
    W->>FUL: POST /ops/fulfillment-orders/{id}/pack (parcel, optional photos)
    FUL--)WH: FulfillmentOrderPacked -> complete PACKING
    W->>FUL: POST /ops/fulfillment-orders/{id}/ship (carrier, tracking number)
    FUL--)INV: FulfillmentOrderShipped -> units SHIPPED
```

- The pre-check answer and the `INSUFFICIENT_STOCK` problem detail state only product-level shortfalls, never which warehouse has what.
- Race: if the reservation fails despite the pre-check, inventory publishes `InventoryReservationFailed`, the order goes **ON_HOLD**, and the seller is notified. The seller can cancel, or the seller or an admin can retry (`POST .../retry-reservation`). A manager cannot, because an on-hold order has no warehouse yet.
- Cancel: seller (or manager) until picking starts -> `FulfillmentOrderCancelled` -> inventory releases, warehouse cancels the task. Because "picking started" reaches fulfillment by event, a cancel issued in the same second as the start may still be accepted; the worker then sees the task cancelled. This is accepted.
- Shipping is its own step after packing (no task type; staff see `PACKED` orders of their warehouse).

### (d) Low-stock alert

The threshold is set by the seller per product (optional) and compared with the seller's **total available stock of that product across all warehouses**.

1. Seller: `PUT /api/v1/low-stock-thresholds/{productId}` (inventory).
2. Any change of `available` (reservation, put away, adjustment, release) recalculates the product total.
3. Total crosses below the threshold -> `LowStockDetected` -> activity notifies the seller. A new alert only after `LowStockResolved` (total back at or above the threshold).
4. Seller dashboard: `GET /api/v1/stock-summaries?lowStock=true`; the seller creates a new inbound shipment.

### (e) Quarantine: seller decides dispose or return

```mermaid
sequenceDiagram
    actor S as Seller
    actor W as Worker
    participant IN as inbound-service
    participant INV as inventory-service
    participant WH as warehouse-service
    participant FUL as fulfillment-service
    participant ACT as activity-service

    IN--)INV: InboundShipmentInspected (rejected units, reasons, photos)
    INV->>INV: Quarantine lot per rejected line, status AWAITING_DECISION (never reservable)
    INV--)ACT: QuarantineLotCreated -> notify seller "decision needed"
    S->>INV: POST /quarantine-lots/{id}/decide
    alt DISPOSE
        INV--)WH: QuarantineDispositionDecided -> DISPOSAL task, auto-assigned
        W->>INV: POST /ops/quarantine-lots/{id}/record-disposal
        INV--)WH: QuarantineLotDisposed -> complete DISPOSAL
        INV--)ACT: QuarantineLotDisposed -> notify seller
    else RETURN_TO_SELLER (return address in the request)
        INV--)FUL: QuarantineDispositionDecided
        FUL->>FUL: Return-to-seller order, READY_FOR_PICKING (no reservation needed)
        FUL--)WH: FulfillmentOrderReadyForPicking -> PICKING, then PACKING tasks
        Note over W,FUL: pick, pack, ship with carrier + tracking number, as in (c)
        FUL--)INV: FulfillmentOrderShipped (type RETURN_TO_SELLER) -> lot RETURNED
        FUL--)ACT: FulfillmentOrderShipped -> notify seller with tracking number
    end
```

- inventory owns the quarantined stock, the lot and the decision. fulfillment owns the return shipment, so carrier and tracking stay in one place. warehouse owns the tasks.
- The decision is final once made; return-to-seller (`RS-`) orders cannot be cancelled by anyone.
- Damaged stock found later (manager `DAMAGED` adjustment, optionally with photos) creates a quarantine lot through the same flow.

### (f) Staff provisioning and task auto-assignment

```mermaid
sequenceDiagram
    actor A as Admin
    actor M as Manager
    participant WH as warehouse-service
    participant KC as Keycloak
    participant ACT as activity-service

    A->>WH: POST /staff-members (first/last name, username, e-mail, role, warehouses)
    WH->>WH: commit staff member PROVISIONING
    WH->>KC: create user (marker attribute), role, warehouse_ids, temporary password
    WH->>WH: store Keycloak user id, status ACTIVE
    WH-->>A: 201 (one-time temporary password, shown once)
    Note over WH,KC: Later changes (membership, role, deactivate) commit a sync job in the same transaction, pushed with retries (ADR-0017 B2)
    M->>WH: POST /staff-members/{id}/absences (from, to)
    Note over WH: Task created from an event (e.g. InboundShipmentSubmitted)
    WH->>WH: candidates = active workers of the task's warehouse, not absent today
    alt candidate found
        WH->>WH: assign to worker with fewest open tasks across all their warehouses (tie: longest since last assignment)
        WH--)ACT: TaskCreated (assignee set) -> notify worker
    else nobody available
        WH->>WH: task stays UNASSIGNED (visible to the warehouse's managers)
        WH--)ACT: TaskCreated (status UNASSIGNED) -> notify managers
    end
    Note over WH,ACT: Later reassignments publish TaskAssigned (notify new assignee) or, if nobody is available, TaskUnassigned (notify managers)
    Note over WH: Start-of-day job per warehouse (warehouse local time)
    WH->>WH: reassign ASSIGNED (not started) tasks of absent workers, then try to assign UNASSIGNED tasks
    M->>WH: POST /tasks/{id}/assign (manual reassignment, any time)
```

- Keycloak failure on creation: `503`, and the record stays `PROVISIONING`.
  - The Admin can retry provisioning, which returns a **new** one-time password. An idempotent replay of the original create request never returns the password; the Admin uses reset-password instead.
  - A `PROVISIONING` record can be corrected (username) or deactivated.
  - A username clash with any unlinked account returns `409 USERNAME_TAKEN`; an e-mail clash returns `409 EMAIL_TAKEN`.
- Deactivation disables the Keycloak user and revokes its sessions; accounts are never deleted. Admin accounts are not managed in the UI.
- Manual reassignment of an `IN_PROGRESS` task keeps it `IN_PROGRESS`. `UNASSIGNED` tasks are retried when a worker is reactivated, a membership is added, or an absence is removed (in addition to the start-of-day job). Deactivated warehouses are skipped by the start-of-day job.
- A worker sees only tasks assigned to them; a manager sees all tasks of their warehouses, including unassigned ones. Assignment is **not a lock**: any worker of the warehouse may do the work in inbound/fulfillment/inventory, and the audit log records who did it.
- Only workers are auto-assigned; managers can assign tasks to anyone in the warehouse, including themselves. An absence recorded for today reassigns that worker's unstarted tasks immediately. The start of day is 06:00 local time by default, configurable per warehouse.
- Started (`IN_PROGRESS`) tasks are never moved automatically.
- Deactivating a staff member disables the Keycloak user and immediately reassigns their unstarted tasks with the same rule.
- Availability model (simplest workable option): managers record absence periods (date ranges) per worker. A worker counts as available on a day if they are active, belong to the warehouse, and have no absence covering that warehouse-local date.

---

## 4. Boundary decisions (agreed)

| # | Topic | Decision |
|---|---|---|
| B1 | Warehouse tasks | Task queue in **warehouse-service**. Results are recorded in the owning service; tasks are opened and closed by events. |
| B2 | Warehouse locations | In **warehouse-service** together with staff and tasks; others keep read models. |
| B3 | Product catalog | Separate **catalog-service**. |
| B4 | Seller data and registration | **seller-service**; Keycloak self-registration plus an application form; pending and rejected accounts are enabled but role-less (allows reapplying). Provisioning on approval follows ADR-0017 B2b (record first, then desired-state sync with retries) using a seller client that may map only `SELLER` and set only `seller_id`. |
| B5 | Attachments | Dedicated **attachment-service**. |
| B6 | Audit and notifications | **activity-service**, in-app only. |
| B7 | Reservation | Event-driven reservation in inventory plus a synchronous read-only pre-check. |
| B8 | Put away / picking | Recorded by inbound / fulfillment; inventory reacts. |
| B9 | Quarantine | **inventory-service** owns quarantined stock as **quarantine lots** (never reservable). **The seller decides** dispose or return. Disposal is recorded in inventory (DISPOSAL task in warehouse). Return-to-seller is a fulfillment order of type `RETURN_TO_SELLER`. |
| B10 | Returns, billing | Deferred. Returns later inside inbound-service. Billing later as its own service; ADR revisit needed. |
| B11 | Low-stock thresholds | inventory-service, per product, compared with the seller's total available stock. |
| B12 | Warehouse selection | Inbound: inbound-service assigns the default inbound warehouse. Outbound: inventory-service chooses at reservation time, because it alone knows per-warehouse stock. |
| B13 | Staff accounts | **warehouse-service** owns staff members, their warehouse membership and absences, and provisions them in Keycloak (ADR-0017 Decision B): synchronous idempotent creation, later changes via a sync job, and a client that may map only worker/manager roles. |
| B14 | Seller view vs. staff view | Separate seller-facing resources without any warehouse data; staff views under `/api/v1/ops/...` (ADR-0017 Decision C2). |

**Return-to-seller (B9), options considered:**
- **(1) Fulfillment order of type `RETURN_TO_SELLER`** (chosen): reuses pick, pack, ship, tasks and the carrier/tracking entry. Inventory treats picks of this type as removal from the quarantine lot instead of from reservations.
- **(2) Inventory handles the return itself** (a return task plus carrier/tracking stored on the lot): one service fewer in the flow, but it duplicates shipping in inventory.

---

## 5. Phasing

| Phase | Services / features | Result |
|---|---|---|
| **0. Walking skeleton** | gateway, **catalog-service** (reference implementation: security, tenancy, problem details, outbox) | A seller (created manually in Keycloak) manages products |
| **1. MVP end-to-end** | + seller-service; inbound-service; warehouse-service (warehouses, locations, **staff accounts and membership**); inventory-service (stock, reservation, warehouse selection, quarantine lots without decision); fulfillment-service (standard orders); activity-service (**audit only**) | Register -> approve -> product -> inbound -> receive -> inspect -> put away -> order -> reserve -> pick -> pack -> ship. Workers use status lists of their warehouse. |
| **2. Complete v1** | + attachment-service (photos); warehouse task queue with auto-assignment, absences, start-of-day job; quarantine decision, disposal and return-to-seller; notifications; low-stock thresholds; stock adjustments | Full scope |
| **Later** | Returns, billing, e-mail, marketplace integrations, scanning / mobile app, transfers between warehouses, cycle counts (moves within a warehouse are in v1: UC-INVENTORY-021, phase-4 PO-9) | Roadmap |

Audit is in the MVP because audit events published before activity-service exists are lost after Kafka's 7-day retention. Staff accounts are in the MVP because warehouse scoping (ADR-0017) depends on them.

---

## 6. Open questions

**None.** All product questions of phase 2 are resolved; the answers are recorded below.

### Decisions log (product owner, phase 2)

| Topic | Decision |
|---|---|
| Seller application | Company name, contact name, phone, country, address; tax number optional. Rejected sellers may reapply. |
| Notifications | In-app only; no e-mail in v1. |
| Rejected items at inspection | Go to quarantine (never reservable); the **seller decides** dispose or return to seller; the warehouse executes. |
| Undecided quarantine lots | No automatic action; the seller is reminded after 14 days; managers see the list of undecided lots. |
| Return address | Any address, prefilled from the seller profile. |
| Count differences at receiving | Record the real count, show the difference to the seller, continue. |
| Order exceeding available stock | Refused immediately; the rare race loser goes on hold. |
| Orders on hold | "Try again" action for the seller and admins; no automatic retry in v1. |
| Order cancellation | The seller can cancel a standard order until picking starts. Return-to-seller (`RS-`) orders cannot be cancelled at all. |
| Recipient data | Buyer name, phone **and** e-mail are all required. Sales channel is free text (max 100 characters). |
| Parcels | One parcel, one tracking number, one warehouse per order. |
| Warehouses and sellers | Warehouses are invisible to sellers. The system assigns the inbound warehouse (default warehouse) and the shipping warehouse (one that can ship the whole order). Sellers see stock totals per product only. |
| Shipping warehouse choice | A warehouse in the recipient's country first, otherwise the one with the most stock of the ordered products. |
| Serialized units | The warehouse generates a barcode per unit at inspection; manufacturer serial optional. Picking must use exactly the reserved units. |
| Inspection | Every unit inspected; partial acceptance with a reason. |
| Staff and warehouses | Staff belong to warehouses. Admins create, deactivate and assign staff in our UI. Only Admins change warehouse membership. |
| First staff password | A one-time temporary password is shown once to the Admin; Keycloak forces a change at first login. |
| Task assignment | Automatic to the worker of the warehouse with the fewest open tasks. Only workers are auto-assigned; managers reassign and may self-assign. Assignment is **not a lock** (warehouse boundary only; the audit log records who did the work). |
| Absences | Managers record absences. An absence for today reassigns the worker's unstarted tasks immediately; a start-of-day job (06:00 local by default, configurable per warehouse) reassigns tasks of absent workers. |
| Shipping step | Its own step after packing (carrier and tracking number), without a task type. |
| Low-stock threshold | Set by the seller per product (optional), compared with the seller's total available stock; one alert per crossing. |
| Products | Tracking mode is fixed once the product is in a submitted inbound shipment. Deactivation is allowed and blocks new shipments and orders. |
| Stock corrections | Sellers see manager corrections as changes to the product total with the reason, without warehouse details. |
| Audit for sellers | Sellers see only seller-relevant actions (a configurable allowlist in activity-service, e.g. received, inspected, put away, shipped, quarantine decided), with actor roles only, not staff names. Internal actions such as `TASK_REASSIGNED` or `INVENTORY_RESERVED` are not shown. |
| Damage found later | A manager's `DAMAGED` adjustment may carry photos; they are validated by attachment-service and linked to the new quarantine lot. |
| Retention | In-app notifications (with read marks and finished reminders) are purged after 90 days. Audit entries are kept indefinitely. |
| Returns and billing | Deferred. |
| Buyer data retention | Recipient personal data (name, phone, e-mail, address) is kept in v1; retention and anonymisation are deferred to a later version. |

### Consistency decisions (orchestrator, phase 3)

Closed gaps found by the db-designers; details in the service files and `events.md`:
- **Conventions:** one shared list of rejection reason codes (`events.md`). IDs, business numbers (`IN-`, `FO-`, `RS-`, `QL-`, `IU`), system actor `system:<service>`, standard technical tables and limits follow **ADR-0018**.
- **catalog:** inactive products remain editable; SKU is editable and unique per seller (case-insensitive); inbound's tracking-mode snapshot at submission is authoritative.
- **inbound:** one line per product; receipt = package count plus optional package flags; `expectedArrivalDate` is required at submit; a draft whose warehouse became inactive moves to the current default at submit.
- **inventory:** seller `onHand` excludes quarantined and picked goods; only active STORAGE locations are reservable; allocation uses as few locations as possible; `COUNT_CORRECTION` is for QUANTITY products only.
- **fulfillment:** one line per product; max 10 packing photos; duplicate external references allowed; retry moves `ON_HOLD` back to `AWAITING_RESERVATION`.
- **warehouse:** staff first/last name, `EMAIL_TAKEN`; open tasks counted across all of a worker's warehouses; the first warehouse becomes default-for-inbound; warehouses and locations can be reactivated.
- **attachment:** sellers see uploader role only; validated-but-unlinked files are kept 7 days, others 24 hours.

---

## 7. ADR notes

- **ADR-0017** is applied: `warehouse_ids` claim, record-first provisioning with least-privilege clients, seller-facing schemas without warehouse data. The `/api/v1/ops/...` path convention for staff views is agreed and is being added to `api-conventions.md`. Data without a warehouse dimension (products, sellers, attachments) stays readable by all staff. Orders before reservation have no warehouse and are visible only to sellers and admins.
- **ADR-0015 + ADR-0017:** ADR-0017 lists audit entries "where they carry a warehouse" as warehouse-scoped data. `audit.AuditRecorded.v1` gets an agreed optional `warehouseId` (additive, ADR-0006 compatible; see `events.md`). Managers see entries of their warehouses plus entries without a warehouse; workers have no audit access. The seller view of audit entries shows only allowlisted actions and has no `details` and no actor ID (role only).
- **Kafka retention (ADR-0005):** read-model owners (catalog, warehouse) offer paginated `/internal/v1/...` backfill endpoints. Compacted topics would need an ADR-0005 amendment.
- **E-mail:** none in v1 (product owner). Keycloak e-mail verification stays off.
- **`audit.events`** is a multi-producer topic by ADR-0015's explicit exception to ADR-0005.
- **ADR-0018** (data and persistence conventions, in progress): UUIDv7 IDs, the system actor `system:<service>` with role `SYSTEM`, business number prefixes, standard outbox/inbox/idempotency tables, the 10 MiB upload limit and max 2,000 SERIALIZED units per inbound line. The service documents reference it instead of repeating the details.
- **Budget:** all 8 service slots are used.
