# Decide quarantine disposition

## Use case info

| Field | Value |
|---|---|
| Use case code | `UC-INVENTORY-006` |
| Service(s) | `inventory-service`, `frontend` (prefill from seller-service profile) |
| Actors | Seller |
| Goal | The seller decides, finally, whether the goods of a quarantine lot are disposed (`DISPOSE`) or sent back (`RETURN_TO_SELLER`) to a return recipient. |

## Preconditions

- The caller has role `SELLER`; the lot belongs to its `seller_id` and has status `AWAITING_DECISION`.
- The client holds the lot's `version`.

## Trigger

`POST /api/v1/quarantine-lots/{lotId}/decide` with an `Idempotency-Key` header.

## Main flow

1. The seller opens the lot (UC-INVENTORY-005) and chooses a decision. For `RETURN_TO_SELLER` the UI prefills the recipient from the seller profile (contact name, phone, address) and the seller's applicant e-mail; the seller may change it to any address.
2. The frontend sends `{ version, decision, returnRecipient? : { name, phone, email, address: { line1, line2?, city, postalCode, region?, country } } }`.
3. inventory-service handles the idempotency key, loads the lot filtered by the token's `seller_id`, checks status `AWAITING_DECISION` and `version`, validates the body.
4. In one transaction it stores `decision`, `decidedAt`, `decidedBy`, the return recipient (for `RETURN_TO_SELLER`), sets status `DISPOSAL_REQUESTED` (for `DISPOSE`) or `RETURN_REQUESTED` (for `RETURN_TO_SELLER`), increments `version`, writes `inventory.QuarantineDispositionDecided.v1` and audit `QUARANTINE_DECISION_MADE` to the outbox, and completes the idempotency record.
5. It returns `200 OK` with the seller view of the lot.
6. Asynchronously: for `DISPOSE`, warehouse-service creates a DISPOSAL task; for `RETURN_TO_SELLER`, fulfillment-service creates a return-to-seller order (`RS-`); activity-service cancels the 14-day reminder and sends no notification.

```mermaid
sequenceDiagram
    actor S as Seller
    participant INV as inventory-service
    participant DB as inventory DB
    participant K as Kafka
    S->>INV: POST /quarantine-lots/{id}/decide [Idempotency-Key] {version, decision, returnRecipient?}
    INV->>DB: load own lot, check AWAITING_DECISION + version
    INV->>DB: decision, status, outbox: DispositionDecided + audit
    INV-->>S: 200 OK
    DB--)K: QuarantineDispositionDecided
    Note over K: DISPOSE -> warehouse DISPOSAL task; RETURN_TO_SELLER -> fulfillment RS order
```

## Alternative flows

- **A1 — `DISPOSE`:** no recipient is accepted; status `DISPOSAL_REQUESTED`.
- **A2 — `RETURN_TO_SELLER`:** recipient required; status `RETURN_REQUESTED`; the goods stay in the lot until the return order is picked and shipped (UC-INVENTORY-016, UC-INVENTORY-017).
- **A3 — Idempotent replay:** stored response returned; no second event.

## Error flows

- **E1 — Missing/invalid token:** `401 UNAUTHENTICATED`.
- **E2 — Role other than `SELLER` (incl. Admin, staff):** `403 ACCESS_DENIED`.
- **E3 — Lot unknown or of another seller:** `404 RESOURCE_NOT_FOUND`.
- **E4 — Lot not `AWAITING_DECISION` (decision already made):** `409 QUARANTINE_DECISION_ALREADY_MADE`.
- **E5 — `version` mismatch:** `409 CONCURRENT_MODIFICATION`.
- **E6 — `RETURN_TO_SELLER` without a complete recipient (name, phone, e-mail, address line 1, city, postal code, country):** `422 RETURN_RECIPIENT_REQUIRED` with field errors.
- **E7 — Invalid recipient format (phone not E.164, invalid e-mail, unknown country, field too long), or recipient given with `DISPOSE`, or unknown decision value:** `422 VALIDATION_FAILED`.
- **E8 — Idempotency problems:** missing key `400 VALIDATION_FAILED` (`errors[].field = "Idempotency-Key"`), reused key/different body `422 IDEMPOTENCY_KEY_REUSED`, in progress `409 IDEMPOTENCY_KEY_IN_PROGRESS` (phase-4 decisions TL-1, TL-2).

## Business rules

- **BR-1:** Only the seller decides; the decision is possible only from `AWAITING_DECISION` and is **final** (cannot be changed or withdrawn).
- **BR-2:** Decisions: `DISPOSE` → `DISPOSAL_REQUESTED`; `RETURN_TO_SELLER` → `RETURN_REQUESTED`.
- **BR-3:** For `RETURN_TO_SELLER` the recipient's name, phone, e-mail and address are all required (they become the mandatory recipient of the return order); `line2` and `region` are optional.
- **BR-4:** The return address may be any address (not only the seller profile address).
- **BR-5:** Undecided lots are never acted on automatically; the 14-day reminder is sent by activity-service.
- **BR-6:** The return recipient is personal data: never logged, not placed in audit `details`, kept in the idempotency record for at most 24 hours.

## Validations

| Field / operation | Rule | Error result |
|---|---|---|
| `Idempotency-Key` header | Required | `400 VALIDATION_FAILED` |
| `version` | Required, equals stored | `422 VALIDATION_FAILED` / `409 CONCURRENT_MODIFICATION` |
| `decision` | `DISPOSE` or `RETURN_TO_SELLER` | `422 VALIDATION_FAILED` |
| `returnRecipient` | Required for `RETURN_TO_SELLER`; must be absent for `DISPOSE` | `422 RETURN_RECIPIENT_REQUIRED` / `422 VALIDATION_FAILED` |
| `returnRecipient.name` | Required, max 200 | `422 RETURN_RECIPIENT_REQUIRED` / `422 VALIDATION_FAILED` |
| `returnRecipient.phone` | Required, E.164 (`^\+[1-9][0-9]{1,14}$`) | `422 RETURN_RECIPIENT_REQUIRED` / `422 VALIDATION_FAILED` |
| `returnRecipient.email` | Required, RFC 5322, max 254 | `422 RETURN_RECIPIENT_REQUIRED` / `422 VALIDATION_FAILED` |
| `address.line1` | Required, max 200 | `422 RETURN_RECIPIENT_REQUIRED` |
| `address.line2` | Optional, max 200 | `422 VALIDATION_FAILED` |
| `address.city` | Required, max 100 | `422 RETURN_RECIPIENT_REQUIRED` |
| `address.postalCode` | Required, max 20 | `422 RETURN_RECIPIENT_REQUIRED` |
| `address.region` | Optional, max 100 | `422 VALIDATION_FAILED` |
| `address.country` | Required, ISO 3166-1 alpha-2 | `422 RETURN_RECIPIENT_REQUIRED` / `422 VALIDATION_FAILED` |

## Data created or changed

- `quarantine_lot`: `decision`, `decided_at`, `decided_by`, `return_recipient_*`, `return_address_*`, `status`, `version + 1`.
- `outbox_event`: `QuarantineDispositionDecided` (topic `inventory.quarantine-lot.events`, key `lotId`), audit. `idempotency_record`.

## Events published / consumed

- **Published `inventory.QuarantineDispositionDecided.v1`:** common lot fields (`lotId`, `lotNumber`, `sellerId`, `warehouseId`, `locationId`, `locationCode`, `productId`, `sku`, `trackingMode`, `quantity`, `units[]`, `sourceType`, `sourceShipmentId`, `sourceShipmentNumber`, `sourceAdjustmentId`), `decision`, `returnRecipient` (only for `RETURN_TO_SELLER`; `name`, `phone`, `email`, `address`), `decidedByUserId`, `decidedAt`. Consumers: warehouse-service (DISPOSAL task), fulfillment-service (return order), activity-service.
- **Published `audit.AuditRecorded.v1`:** `QUARANTINE_DECISION_MADE`.

## Authorization

- `SELLER`, own lots only.

## Audit and traceability

- Audit `QUARANTINE_DECISION_MADE`: actor = seller `sub`, `sellerId`, `warehouseId`, `resourceType` = `QUARANTINE_LOT`, `details` = `{ lotNumber, decision }` — **no recipient personal data**. Seller-visible.

## Open decisions

- None. (Resolved: see phase-4-decisions.md TL-5: `QUARANTINE_DECISION_ALREADY_MADE` is `409`.)

## Acceptance criteria

- [ ] `DISPOSE` on an `AWAITING_DECISION` lot returns `200`, status `DISPOSAL_REQUESTED`, and writes one `QuarantineDispositionDecided` without `returnRecipient` plus one audit event.
- [ ] `RETURN_TO_SELLER` with a complete recipient returns `200`, status `RETURN_REQUESTED`, and the event carries the recipient exactly as sent.
- [ ] `RETURN_TO_SELLER` without phone (or without e-mail, name, line 1, city, postal code or country) returns `422 RETURN_RECIPIENT_REQUIRED`.
- [ ] A phone `0555123` returns `422 VALIDATION_FAILED`.
- [ ] A second decision on the same lot returns `409 QUARANTINE_DECISION_ALREADY_MADE`.
- [ ] The audit event `details` contain no recipient name, phone, e-mail or address.
- [ ] A replay with the same key returns the stored response and writes no second event.
- [ ] Error flows return the specified HTTP status and error code.
- [ ] Unauthorized roles get 403; missing/invalid credentials get 401.
