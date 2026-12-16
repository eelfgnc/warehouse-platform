# Use Cases

The central reference for user and system behaviour. Development agents read business rules **from here** (`docs/` is not in git).

## Conventions

- Use case codes follow `UC-<MODULE>-NNN`; `<MODULE>` is upper-case and stable, the number is three digits within the module.
- File path: `architecture/use-cases/<module-folder>/UC-<MODULE>-NNN.md`.
- New use cases take the next number after the current highest; deleted codes are never reused.
- Every use case follows the [template](TEMPLATE.md). Flows are drawn with Mermaid.
- Undecided expectations are marked under **Open decisions**.

## Module index

| Module | Code | Status | Use cases |
|---|---|---|---|
| Seller | `SELLER` | Draft | 9: [SELLER-001](seller/UC-SELLER-001.md), [SELLER-002](seller/UC-SELLER-002.md), [SELLER-003](seller/UC-SELLER-003.md), [SELLER-004](seller/UC-SELLER-004.md), [SELLER-005](seller/UC-SELLER-005.md), [SELLER-006](seller/UC-SELLER-006.md), [SELLER-007](seller/UC-SELLER-007.md), [SELLER-008](seller/UC-SELLER-008.md), [SELLER-009](seller/UC-SELLER-009.md) |
| Catalog | `CATALOG` | Draft | 6: [CATALOG-001](catalog/UC-CATALOG-001.md), [CATALOG-002](catalog/UC-CATALOG-002.md), [CATALOG-003](catalog/UC-CATALOG-003.md), [CATALOG-004](catalog/UC-CATALOG-004.md), [CATALOG-005](catalog/UC-CATALOG-005.md), [CATALOG-006](catalog/UC-CATALOG-006.md) |
| Warehouse | `WAREHOUSE` | Draft | 29: [WAREHOUSE-001](warehouse/UC-WAREHOUSE-001.md), [WAREHOUSE-002](warehouse/UC-WAREHOUSE-002.md), [WAREHOUSE-003](warehouse/UC-WAREHOUSE-003.md), [WAREHOUSE-004](warehouse/UC-WAREHOUSE-004.md), [WAREHOUSE-005](warehouse/UC-WAREHOUSE-005.md), [WAREHOUSE-006](warehouse/UC-WAREHOUSE-006.md), [WAREHOUSE-007](warehouse/UC-WAREHOUSE-007.md), [WAREHOUSE-008](warehouse/UC-WAREHOUSE-008.md), [WAREHOUSE-009](warehouse/UC-WAREHOUSE-009.md), [WAREHOUSE-010](warehouse/UC-WAREHOUSE-010.md), [WAREHOUSE-011](warehouse/UC-WAREHOUSE-011.md), [WAREHOUSE-012](warehouse/UC-WAREHOUSE-012.md), [WAREHOUSE-013](warehouse/UC-WAREHOUSE-013.md), [WAREHOUSE-014](warehouse/UC-WAREHOUSE-014.md), [WAREHOUSE-015](warehouse/UC-WAREHOUSE-015.md), [WAREHOUSE-016](warehouse/UC-WAREHOUSE-016.md), [WAREHOUSE-017](warehouse/UC-WAREHOUSE-017.md), [WAREHOUSE-018](warehouse/UC-WAREHOUSE-018.md), [WAREHOUSE-019](warehouse/UC-WAREHOUSE-019.md), [WAREHOUSE-020](warehouse/UC-WAREHOUSE-020.md), [WAREHOUSE-021](warehouse/UC-WAREHOUSE-021.md), [WAREHOUSE-022](warehouse/UC-WAREHOUSE-022.md), [WAREHOUSE-023](warehouse/UC-WAREHOUSE-023.md), [WAREHOUSE-024](warehouse/UC-WAREHOUSE-024.md), [WAREHOUSE-025](warehouse/UC-WAREHOUSE-025.md), [WAREHOUSE-026](warehouse/UC-WAREHOUSE-026.md), [WAREHOUSE-027](warehouse/UC-WAREHOUSE-027.md), [WAREHOUSE-028](warehouse/UC-WAREHOUSE-028.md), [WAREHOUSE-029](warehouse/UC-WAREHOUSE-029.md) |
| Inbound | `INBOUND` | Draft | 11: [INBOUND-001](inbound/UC-INBOUND-001.md), [INBOUND-002](inbound/UC-INBOUND-002.md), [INBOUND-003](inbound/UC-INBOUND-003.md), [INBOUND-004](inbound/UC-INBOUND-004.md), [INBOUND-005](inbound/UC-INBOUND-005.md), [INBOUND-006](inbound/UC-INBOUND-006.md), [INBOUND-007](inbound/UC-INBOUND-007.md), [INBOUND-008](inbound/UC-INBOUND-008.md), [INBOUND-009](inbound/UC-INBOUND-009.md), [INBOUND-010](inbound/UC-INBOUND-010.md), [INBOUND-011](inbound/UC-INBOUND-011.md) |
| Inventory | `INVENTORY` | Draft | 21: [INVENTORY-001](inventory/UC-INVENTORY-001.md), [INVENTORY-002](inventory/UC-INVENTORY-002.md), [INVENTORY-003](inventory/UC-INVENTORY-003.md), [INVENTORY-004](inventory/UC-INVENTORY-004.md), [INVENTORY-005](inventory/UC-INVENTORY-005.md), [INVENTORY-006](inventory/UC-INVENTORY-006.md), [INVENTORY-007](inventory/UC-INVENTORY-007.md), [INVENTORY-008](inventory/UC-INVENTORY-008.md), [INVENTORY-009](inventory/UC-INVENTORY-009.md), [INVENTORY-010](inventory/UC-INVENTORY-010.md), [INVENTORY-011](inventory/UC-INVENTORY-011.md), [INVENTORY-012](inventory/UC-INVENTORY-012.md), [INVENTORY-013](inventory/UC-INVENTORY-013.md), [INVENTORY-014](inventory/UC-INVENTORY-014.md), [INVENTORY-015](inventory/UC-INVENTORY-015.md), [INVENTORY-016](inventory/UC-INVENTORY-016.md), [INVENTORY-017](inventory/UC-INVENTORY-017.md), [INVENTORY-018](inventory/UC-INVENTORY-018.md), [INVENTORY-019](inventory/UC-INVENTORY-019.md), [INVENTORY-020](inventory/UC-INVENTORY-020.md), [INVENTORY-021](inventory/UC-INVENTORY-021.md) |
| Fulfillment | `FULFILLMENT` | Draft | 14: [FULFILLMENT-001](fulfillment/UC-FULFILLMENT-001.md), [FULFILLMENT-002](fulfillment/UC-FULFILLMENT-002.md), [FULFILLMENT-003](fulfillment/UC-FULFILLMENT-003.md), [FULFILLMENT-004](fulfillment/UC-FULFILLMENT-004.md), [FULFILLMENT-005](fulfillment/UC-FULFILLMENT-005.md), [FULFILLMENT-006](fulfillment/UC-FULFILLMENT-006.md), [FULFILLMENT-007](fulfillment/UC-FULFILLMENT-007.md), [FULFILLMENT-008](fulfillment/UC-FULFILLMENT-008.md), [FULFILLMENT-009](fulfillment/UC-FULFILLMENT-009.md), [FULFILLMENT-010](fulfillment/UC-FULFILLMENT-010.md), [FULFILLMENT-011](fulfillment/UC-FULFILLMENT-011.md), [FULFILLMENT-012](fulfillment/UC-FULFILLMENT-012.md), [FULFILLMENT-013](fulfillment/UC-FULFILLMENT-013.md), [FULFILLMENT-014](fulfillment/UC-FULFILLMENT-014.md) |
| Attachment | `ATTACHMENT` | Draft | 6: [ATTACHMENT-001](attachment/UC-ATTACHMENT-001.md), [ATTACHMENT-002](attachment/UC-ATTACHMENT-002.md), [ATTACHMENT-003](attachment/UC-ATTACHMENT-003.md), [ATTACHMENT-004](attachment/UC-ATTACHMENT-004.md), [ATTACHMENT-005](attachment/UC-ATTACHMENT-005.md), [ATTACHMENT-006](attachment/UC-ATTACHMENT-006.md) |
| Activity | `ACTIVITY` | Draft | 8: [ACTIVITY-001](activity/UC-ACTIVITY-001.md), [ACTIVITY-002](activity/UC-ACTIVITY-002.md), [ACTIVITY-003](activity/UC-ACTIVITY-003.md), [ACTIVITY-004](activity/UC-ACTIVITY-004.md), [ACTIVITY-005](activity/UC-ACTIVITY-005.md), [ACTIVITY-006](activity/UC-ACTIVITY-006.md), [ACTIVITY-007](activity/UC-ACTIVITY-007.md), [ACTIVITY-008](activity/UC-ACTIVITY-008.md) |

Total: 104 use cases. Open decisions raised while writing them, and how they were resolved, are recorded in [phase-4-decisions.md](phase-4-decisions.md); where a use case and an earlier design document still disagree, that file wins.

### Seller (`SELLER`)

- [UC-SELLER-001](seller/UC-SELLER-001.md) — Submit a seller application
- [UC-SELLER-002](seller/UC-SELLER-002.md) — View own application status
- [UC-SELLER-003](seller/UC-SELLER-003.md) — List and view seller applications
- [UC-SELLER-004](seller/UC-SELLER-004.md) — Approve a seller application
- [UC-SELLER-005](seller/UC-SELLER-005.md) — Reject a seller application
- [UC-SELLER-006](seller/UC-SELLER-006.md) — Provision an approved seller in Keycloak (sync and retry)
- [UC-SELLER-007](seller/UC-SELLER-007.md) — List and view sellers (staff)
- [UC-SELLER-008](seller/UC-SELLER-008.md) — View and update own seller profile
- [UC-SELLER-009](seller/UC-SELLER-009.md) — Admin updates a seller profile

### Catalog (`CATALOG`)

- [UC-CATALOG-001](catalog/UC-CATALOG-001.md) — Create a product
- [UC-CATALOG-002](catalog/UC-CATALOG-002.md) — List and view products
- [UC-CATALOG-003](catalog/UC-CATALOG-003.md) — Update a product
- [UC-CATALOG-004](catalog/UC-CATALOG-004.md) — Deactivate or reactivate a product
- [UC-CATALOG-005](catalog/UC-CATALOG-005.md) — Lock the tracking mode when an inbound shipment is submitted
- [UC-CATALOG-006](catalog/UC-CATALOG-006.md) — Serve product snapshots for read-model backfill

### Warehouse (`WAREHOUSE`)

- [UC-WAREHOUSE-001](warehouse/UC-WAREHOUSE-001.md) — Create a warehouse
- [UC-WAREHOUSE-002](warehouse/UC-WAREHOUSE-002.md) — List and view warehouses
- [UC-WAREHOUSE-003](warehouse/UC-WAREHOUSE-003.md) — Update a warehouse
- [UC-WAREHOUSE-004](warehouse/UC-WAREHOUSE-004.md) — Deactivate or reactivate a warehouse
- [UC-WAREHOUSE-005](warehouse/UC-WAREHOUSE-005.md) — Change the default inbound warehouse
- [UC-WAREHOUSE-006](warehouse/UC-WAREHOUSE-006.md) — Create a location
- [UC-WAREHOUSE-007](warehouse/UC-WAREHOUSE-007.md) — List and view locations
- [UC-WAREHOUSE-008](warehouse/UC-WAREHOUSE-008.md) — Update a location
- [UC-WAREHOUSE-009](warehouse/UC-WAREHOUSE-009.md) — Deactivate or reactivate a location
- [UC-WAREHOUSE-010](warehouse/UC-WAREHOUSE-010.md) — Create a staff member account
- [UC-WAREHOUSE-011](warehouse/UC-WAREHOUSE-011.md) — List and view staff members
- [UC-WAREHOUSE-012](warehouse/UC-WAREHOUSE-012.md) — Update a staff member (names, e-mail, role, username)
- [UC-WAREHOUSE-013](warehouse/UC-WAREHOUSE-013.md) — Change a staff member's warehouse membership
- [UC-WAREHOUSE-014](warehouse/UC-WAREHOUSE-014.md) — Deactivate or reactivate a staff member
- [UC-WAREHOUSE-015](warehouse/UC-WAREHOUSE-015.md) — Reset a staff member's password
- [UC-WAREHOUSE-016](warehouse/UC-WAREHOUSE-016.md) — Retry staff provisioning
- [UC-WAREHOUSE-017](warehouse/UC-WAREHOUSE-017.md) — Synchronise staff members to Keycloak (background)
- [UC-WAREHOUSE-018](warehouse/UC-WAREHOUSE-018.md) — Record a staff absence
- [UC-WAREHOUSE-019](warehouse/UC-WAREHOUSE-019.md) — List staff absences
- [UC-WAREHOUSE-020](warehouse/UC-WAREHOUSE-020.md) — Remove a staff absence
- [UC-WAREHOUSE-021](warehouse/UC-WAREHOUSE-021.md) — Auto-assign a task to a worker
- [UC-WAREHOUSE-022](warehouse/UC-WAREHOUSE-022.md) — Open and close tasks from inbound shipment events
- [UC-WAREHOUSE-023](warehouse/UC-WAREHOUSE-023.md) — Open and close tasks from fulfillment order events
- [UC-WAREHOUSE-024](warehouse/UC-WAREHOUSE-024.md) — Open and close disposal tasks from quarantine lot events
- [UC-WAREHOUSE-025](warehouse/UC-WAREHOUSE-025.md) — List and view tasks
- [UC-WAREHOUSE-026](warehouse/UC-WAREHOUSE-026.md) — Start a task
- [UC-WAREHOUSE-027](warehouse/UC-WAREHOUSE-027.md) — Manually assign or reassign a task
- [UC-WAREHOUSE-028](warehouse/UC-WAREHOUSE-028.md) — Run the start-of-day job per warehouse
- [UC-WAREHOUSE-029](warehouse/UC-WAREHOUSE-029.md) — Serve warehouse and location snapshots for read-model backfill

### Inbound (`INBOUND`)

- [UC-INBOUND-001](inbound/UC-INBOUND-001.md) — Create inbound shipment draft
- [UC-INBOUND-002](inbound/UC-INBOUND-002.md) — Edit inbound shipment draft
- [UC-INBOUND-003](inbound/UC-INBOUND-003.md) — Submit inbound shipment
- [UC-INBOUND-004](inbound/UC-INBOUND-004.md) — Cancel inbound shipment (seller)
- [UC-INBOUND-005](inbound/UC-INBOUND-005.md) — Cancel submitted inbound shipment (staff)
- [UC-INBOUND-006](inbound/UC-INBOUND-006.md) — View inbound shipments (seller view)
- [UC-INBOUND-007](inbound/UC-INBOUND-007.md) — View inbound shipments (staff view)
- [UC-INBOUND-008](inbound/UC-INBOUND-008.md) — Record receipt of an inbound shipment
- [UC-INBOUND-009](inbound/UC-INBOUND-009.md) — Record inspection of an inbound shipment
- [UC-INBOUND-010](inbound/UC-INBOUND-010.md) — Record put away of accepted items
- [UC-INBOUND-011](inbound/UC-INBOUND-011.md) — Maintain product, warehouse and location read models (inbound)

### Inventory (`INVENTORY`)

- [UC-INVENTORY-001](inventory/UC-INVENTORY-001.md) — View stock totals and correction history (seller view)
- [UC-INVENTORY-002](inventory/UC-INVENTORY-002.md) — View own serialized units (seller view)
- [UC-INVENTORY-003](inventory/UC-INVENTORY-003.md) — View stock items and inventory units (staff view)
- [UC-INVENTORY-004](inventory/UC-INVENTORY-004.md) — Manage low-stock thresholds
- [UC-INVENTORY-005](inventory/UC-INVENTORY-005.md) — View quarantine lots (seller and staff views)
- [UC-INVENTORY-006](inventory/UC-INVENTORY-006.md) — Decide quarantine disposition
- [UC-INVENTORY-007](inventory/UC-INVENTORY-007.md) — Record quarantine disposal
- [UC-INVENTORY-008](inventory/UC-INVENTORY-008.md) — Adjust stock: count correction, lost, found
- [UC-INVENTORY-009](inventory/UC-INVENTORY-009.md) — Record damaged stock (DAMAGED adjustment to quarantine)
- [UC-INVENTORY-010](inventory/UC-INVENTORY-010.md) — View stock adjustments (staff view)
- [UC-INVENTORY-011](inventory/UC-INVENTORY-011.md) — Check availability for a fulfillment order (internal pre-check)
- [UC-INVENTORY-012](inventory/UC-INVENTORY-012.md) — Create quarantine lots from inspection rejections
- [UC-INVENTORY-013](inventory/UC-INVENTORY-013.md) — Add stock on put away
- [UC-INVENTORY-014](inventory/UC-INVENTORY-014.md) — Reserve stock for a fulfillment order
- [UC-INVENTORY-015](inventory/UC-INVENTORY-015.md) — Release reservation on order cancellation
- [UC-INVENTORY-016](inventory/UC-INVENTORY-016.md) — Consume stock on picking
- [UC-INVENTORY-017](inventory/UC-INVENTORY-017.md) — Track packing and shipping of units; complete return to seller
- [UC-INVENTORY-018](inventory/UC-INVENTORY-018.md) — Detect low stock on stock changes
- [UC-INVENTORY-019](inventory/UC-INVENTORY-019.md) — Maintain product, warehouse and location read models (inventory)
- [UC-INVENTORY-020](inventory/UC-INVENTORY-020.md) — Report stock occupancy of a location (internal)
- [UC-INVENTORY-021](inventory/UC-INVENTORY-021.md) — Move stock between locations

### Fulfillment (`FULFILLMENT`)

- [UC-FULFILLMENT-001](fulfillment/UC-FULFILLMENT-001.md) — Create a standard fulfillment order
- [UC-FULFILLMENT-002](fulfillment/UC-FULFILLMENT-002.md) — View own fulfillment orders (seller view)
- [UC-FULFILLMENT-003](fulfillment/UC-FULFILLMENT-003.md) — Cancel a standard fulfillment order
- [UC-FULFILLMENT-004](fulfillment/UC-FULFILLMENT-004.md) — Retry the reservation of an on-hold order
- [UC-FULFILLMENT-005](fulfillment/UC-FULFILLMENT-005.md) — Make an order ready for picking after a successful reservation
- [UC-FULFILLMENT-006](fulfillment/UC-FULFILLMENT-006.md) — Put an order on hold after a failed reservation
- [UC-FULFILLMENT-007](fulfillment/UC-FULFILLMENT-007.md) — Create a return-to-seller order from a quarantine decision
- [UC-FULFILLMENT-008](fulfillment/UC-FULFILLMENT-008.md) — Mark picking as started from the warehouse task
- [UC-FULFILLMENT-009](fulfillment/UC-FULFILLMENT-009.md) — View fulfillment orders of my warehouses (staff view)
- [UC-FULFILLMENT-010](fulfillment/UC-FULFILLMENT-010.md) — Confirm picking of an order
- [UC-FULFILLMENT-011](fulfillment/UC-FULFILLMENT-011.md) — Record packing of an order
- [UC-FULFILLMENT-012](fulfillment/UC-FULFILLMENT-012.md) — Ship an order with carrier and tracking number
- [UC-FULFILLMENT-013](fulfillment/UC-FULFILLMENT-013.md) — Keep the product read model up to date
- [UC-FULFILLMENT-014](fulfillment/UC-FULFILLMENT-014.md) — Correct carrier and tracking number of a shipped order

### Attachment (`ATTACHMENT`)

- [UC-ATTACHMENT-001](attachment/UC-ATTACHMENT-001.md) — Upload an attachment
- [UC-ATTACHMENT-002](attachment/UC-ATTACHMENT-002.md) — View attachment metadata and download its content
- [UC-ATTACHMENT-003](attachment/UC-ATTACHMENT-003.md) — Delete an unlinked attachment
- [UC-ATTACHMENT-004](attachment/UC-ATTACHMENT-004.md) — Validate attachment references for another service
- [UC-ATTACHMENT-005](attachment/UC-ATTACHMENT-005.md) — Link attachments referenced by business events
- [UC-ATTACHMENT-006](attachment/UC-ATTACHMENT-006.md) — Clean up orphaned and failed uploads

### Activity (`ACTIVITY`)

- [UC-ACTIVITY-001](activity/UC-ACTIVITY-001.md) — Record an audit entry
- [UC-ACTIVITY-002](activity/UC-ACTIVITY-002.md) — Seller views the activity history of their own data
- [UC-ACTIVITY-003](activity/UC-ACTIVITY-003.md) — Staff query the audit log
- [UC-ACTIVITY-004](activity/UC-ACTIVITY-004.md) — Notify sellers, applicants and admins about business events
- [UC-ACTIVITY-005](activity/UC-ACTIVITY-005.md) — Notify staff about task assignments and unassigned tasks
- [UC-ACTIVITY-006](activity/UC-ACTIVITY-006.md) — Remind the seller of an undecided quarantine lot after 14 days
- [UC-ACTIVITY-007](activity/UC-ACTIVITY-007.md) — Read my notifications and mark them as read
- [UC-ACTIVITY-008](activity/UC-ACTIVITY-008.md) — Purge expired notifications, reminders and inbox rows

## Status definitions

- **Draft:** Use cases written, awaiting product owner approval.
- **Approved:** Approved by the product owner; issues may be created from them.
- **Implemented:** All acceptance criteria are met by merged code.
