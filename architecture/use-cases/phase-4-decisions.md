# Phase 4 decisions

Open decisions and design conflicts found while writing the use cases, and how they were resolved. **PO** = decided by the product owner; **TL** = decided by the orchestrator (tech lead) as a technical default. Use cases and design documents were updated to match; where a use case and an earlier document still disagree, this file wins until the earlier document is fixed.

## Product decisions (PO)

| # | Topic | Decision | Affects |
|---|---|---|---|
| PO-1 | Manager note on stock adjustments / quarantine | The adjustment `note` is **staff-only** and never shown to sellers. A separate optional `sellerNote` (max 500 chars) is what the seller sees on the quarantine lot and in the notification. `StockAdjusted` carries `sellerNote`, not `note`. | UC-INVENTORY-005/008/009, UC-ACTIVITY-004, inventory service + DB docs, events.md |
| PO-2 | Packing photos | Sellers **can** see packing photos: the seller order detail exposes `packingAttachmentIds`; attachment-service lets a seller download an attachment whose `sellerId` is their own. | UC-FULFILLMENT-002/011, UC-ATTACHMENT-002 |
| PO-3 | Wrong tracking number after `SHIPPED` | Manager (of the order's warehouse) or Admin can correct carrier and tracking number with `version`; audited as `ORDER_TRACKING_CORRECTED` (old and new values). No new business event in v1. | new UC-FULFILLMENT-014, fulfillment service doc |
| PO-4 | Mandatory reasons | Stock adjustment `note` is **required** for every adjustment type. Cancellation reason is **required for staff** cancellations and **optional for seller** cancellations (inbound and fulfillment). | UC-INVENTORY-008/009, UC-INBOUND-004/005, UC-FULFILLMENT-003 |
| PO-5 | Deactivating a location that holds stock | **Blocked**: warehouse-service asks inventory-service (internal, `SERVICE` role or forwarded token) whether the location holds any stock; if it does → `409 LOCATION_NOT_EMPTY`. | UC-WAREHOUSE-009, UC-INVENTORY (internal occupancy query), warehouse + inventory service docs |
| PO-6 | Past `expectedArrivalDate` | Not allowed: today or later (warehouse time zone of the default inbound warehouse), else `422 VALIDATION_FAILED`. | UC-INBOUND-001/002 |
| PO-7 | `FOUND` serialized unit | Only in the **same warehouse** where it was written off as lost; otherwise `422 UNIT_WAREHOUSE_MISMATCH`. | UC-INVENTORY-008 |
| PO-8 | Staff seeing `DRAFT` inbound shipments | **No**: staff views list only submitted and later statuses. | UC-INBOUND-007 |

## Technical decisions (TL)

| # | Topic | Decision |
|---|---|---|
| TL-1 | 400 vs 422 | Request-body field rules, including "required", → `422 VALIDATION_FAILED`. Malformed JSON / wrong types in the body → `400 MALFORMED_REQUEST`. Invalid path parameters (e.g. a non-UUID id), invalid query parameters and missing/invalid required headers (e.g. a required `Idempotency-Key`) → `400 VALIDATION_FAILED`. |
| TL-2 | Idempotency key still in progress | `409 IDEMPOTENCY_KEY_IN_PROGRESS` (new generic code). |
| TL-3 | Upload limits | `413 FILE_TOO_LARGE` and `415 UNSUPPORTED_MEDIA_TYPE` are allowed statuses (added to api-conventions). |
| TL-4 | Technical role | Realm role `SERVICE` on one client-credentials client per service. `/internal/**` accepts `SERVICE` or a forwarded user token as each UC states. |
| TL-5 | Derived statuses | Duplicate business keys and illegal state → `409`; business-rule violations → `422` (as the planners derived from api-conventions §4). `TASK_NOT_ASSIGNED_TO_CALLER` stays `422`; a worker who is not the assignee gets `404`. |
| TL-6 | `version` on action endpoints | Required where the service doc says so; optional elsewhere; a mismatch always returns `409 CONCURRENT_MODIFICATION`. |
| TL-7 | No-change `PUT` | No write, no event, no audit, `version` unchanged — in every service (catalog behaviour). |
| TL-8 | events.md vs data model | `events.md` is the contract and wins: `ProductSnapshot` includes `barcode`; `InspectionCompleted.completedByUserId` follows events.md. |
| TL-9 | Consumer error handling | Transient errors (database/broker unavailable): retry 3 times, then dead-letter topic. Non-transient errors (payload that cannot be parsed, unknown enum value such as `holdReason`, a state that should be impossible): no retry, straight to the dead-letter topic, logged at ERROR. Late events whose effect has already happened or been superseded (as documented per service, e.g. a reservation event for a cancelled order) are acknowledged and ignored, not dead-lettered. |
| TL-10 | Notifications endpoints | Any authenticated user (a rejected applicant has no role but must read their notification). |
| TL-11 | Inactive staff with a valid token | Treated as having no warehouse scope (empty results / 403 on writes). |
| TL-12 | Limits | Max 100 lines per inbound shipment and per fulfillment order; max 50 packages per shipment; quantity per line 1–100 000; max 10 photos per inspection line, per adjustment and per packing; parcel weight ≤ 1 000 kg, each dimension ≤ 300 cm; max 100 IDs per internal batch call. |
| TL-13 | Lists | Default sort `createdAt desc` unless the list has a natural order: staff inbound list `expectedArrivalDate asc`, locations `code asc`, absences `fromDate asc`, sellers `companyName asc`, audit/notifications newest first. Allowed sort fields are those each UC lists. Date filters `from`/`to` mean **overlap**. |
| TL-14 | Matching and names | Barcode/serial comparison: exact after trimming (case-sensitive). File names longer than 255 characters after sanitising are rejected. `Content-Disposition: inline`. Multipart fields `file`, `sellerId`. |
| TL-15 | Idempotent no-ops | Making the current default warehouse default again, assigning a task to its current assignee → `200` without change. Unknown referenced `warehouseId` in a body → `404`. |
| TL-16 | Staff management details | Manager sees only the warehouse IDs that overlap their own. A staff member needs at least one warehouse. Retry-provisioning is allowed in any sync status (repair push), like sellers. Password reset is not allowed for `INACTIVE` members (`409 INVALID_STATE_TRANSITION`) and revokes existing sessions. Changing a username after the Keycloak user exists → `422 VALIDATION_FAILED`. Role change Manager→Worker re-runs auto-assignment for unassigned tasks of their warehouses. |
| TL-17 | Absences | Past absences may be recorded (for the record) but only future/current ones may be deleted; "today" uses the warehouse's time zone, and for multi-warehouse staff each warehouse's own. |
| TL-18 | Seller applications | A caller who already has `SELLER` → `409 ALREADY_A_SELLER`. An approved seller can still read `/seller-applications/me`. No application → `404`. |
| TL-19 | Privacy in audit | `SELLER_PROFILE_UPDATED` records changed field names only. Sync `lastError`/`attempts` visible to Admin only. Admin retry-provisioning is audited. |
| TL-20 | Smaller defaults | Threshold allowed on inactive products; inactive products are listed in stock summaries; return-to-seller orders are still created for deactivated products; reassigning a task does not notify the previous assignee in v1; put-away rejects a duplicate line+location in one request; `mark-all-read` returns `200 {unreadCount}`; the audit list includes `details`; staff may add an optional note to a disposal. |

## Follow-up decisions (TL, while applying the above)

| # | Topic | Decision |
|---|---|---|
| TL-21 | PO-1 storage | No lot-level `seller_note` column: for a `DAMAGED` lot the seller-visible `quarantine_lot_reason.note` is filled from the adjustment's `sellerNote`. `sellerNote` is required when the damage reason is `OTHER` (`422 REJECTION_NOTE_REQUIRED`). It is not shown in the seller's adjustment history. |
| TL-22 | New audit actions | `SELLER_PROVISIONING_RETRIED`, `STAFF_PROVISIONING_RETRIED` (accepted). `ORDER_TRACKING_CORRECTED` is seller-visible in the activity history; no notification. |
| TL-23 | Staff and `DRAFT` shipments | Because staff cannot see drafts (PO-8), any staff action on a `DRAFT` shipment returns `404`. |
| TL-24 | Absences in several warehouses | An absence counts as past only if it is past in every one of the member's warehouses. |
| TL-25 | Attachment reference validation | The internal validation endpoint takes a forwarded staff token (it validates photos staff attach); `SERVICE` and `SELLER` tokens are rejected. |
| TL-26 | Location type change | Changing the `type` of a location that holds stock is blocked like deactivation (PO-5): `409 LOCATION_NOT_EMPTY`. |
| TL-27 | Seller profile | A `companyName` sent by a seller on their own profile is rejected with `422 VALIDATION_FAILED` (only Admin may change it). |
| TL-28 | Remaining open decisions | Items still listed under "Open decisions" in a use case are minor and are decided in the phase 5 implementation issue that implements that use case; such an issue states the decision explicitly so development agents never decide on their own. |
