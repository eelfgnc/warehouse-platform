GitHub issue: #99

# feat(fulfillment): reservation results, on-hold and retry

> Epic: [[EPIC-007]] · Proposed sprint: 5 · Phase: MVP · Parallel group: Z · Area: `backend:fulfillment-service`

## Goal
Move orders to READY_FOR_PICKING or ON_HOLD from inventory's reservation events; sellers/admins retry on-hold orders.

## Related documents
- `architecture/use-cases/fulfillment/UC-FULFILLMENT-005.md` (UC-FULFILLMENT-005: Make an order ready for picking after a successful reservation)
- `architecture/use-cases/fulfillment/UC-FULFILLMENT-006.md` (UC-FULFILLMENT-006: Put an order on hold after a failed reservation)
- `architecture/use-cases/fulfillment/UC-FULFILLMENT-004.md` (UC-FULFILLMENT-004: Retry the reservation of an on-hold order)
- `architecture/services/fulfillment-service.md`
- `architecture/database/fulfillment-service.md`
- `architecture/services/events.md` (event contracts)
- `architecture/api-conventions.md`
- `services/catalog-service/README.md` (patterns to follow)
- `architecture/use-cases/phase-4-decisions.md` (binding; wins over older documents)

## Scope
- Consumers of `InventoryReserved` (warehouse + pick list, `FulfillmentOrderReadyForPicking`) and `InventoryReservationFailed` (`ON_HOLD`, `FulfillmentOrderPutOnHold`).
- `POST /api/v1/fulfillment-orders/{id}/retry-reservation` (Seller, Admin): pre-check again, back to `AWAITING_RESERVATION`, `FulfillmentOrderReservationRetried`; audit `RESERVATION_RETRIED`.

## Out of scope
- Cancellation ([[EPIC-007]]/05 (#102)).

## Acceptance criteria
- [ ] All acceptance criteria of the linked use cases are covered by automated tests (unit + Testcontainers integration); test names or comments cite the UC and criterion.
- [ ] `InventoryReserved` for a cancelled order leaves it cancelled.
- [ ] Retry of a non-`ON_HOLD` order -> `409 ORDER_NOT_ON_HOLD`; still short -> `422 INSUFFICIENT_STOCK`.
- [ ] Unknown `reason` enum -> DLT without retry (TL-9).
- [ ] Errors are problem details with the codes of the use cases (api-conventions, phase-4 TL-1/TL-5); missing token -> `401`, wrong role -> `403`; warehouse scope and seller tenancy follow ADR-0017 (out of scope -> `404`/empty page).
- [ ] `./mvnw verify` passes (line coverage >= 75 %); `openapi.json` regenerated and committed (drift test green); CI green.
- [ ] Published events and audit entries go through the outbox in the business transaction and match `architecture/services/events.md` and the service's audit list; consumers deduplicate via the inbox and follow TL-9.

## Dependencies
- [[EPIC-007]]/03 (#96) — feat(fulfillment): create standard orders and seller order views

## Definition of done
- One PR for this issue only, description contains `Closes #<this issue>`; branch `feature/<issue-no>-reservation-results-retry` (or `chore/...`).
- If a product decision is unclear or tests fail, comment on this issue instead of opening a PR.
