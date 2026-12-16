GitHub issue: #105

# feat(inventory): release reservation on order cancellation

> Epic: [[EPIC-006]] · Proposed sprint: 5 · Phase: MVP · Parallel group: AC · Area: `backend:inventory-service`

## Goal
Give reserved stock back when a fulfillment order is cancelled.

## Related documents
- `architecture/use-cases/inventory/UC-INVENTORY-015.md` (UC-INVENTORY-015: Release reservation on order cancellation)
- `architecture/services/inventory-service.md`
- `architecture/database/inventory-service.md`
- `architecture/services/events.md` (event contracts)
- `architecture/api-conventions.md`
- `services/catalog-service/README.md` (patterns to follow)
- `architecture/use-cases/phase-4-decisions.md` (binding; wins over older documents)

## Scope
- Consumer of `FulfillmentOrderCancelled`: release an `ACTIVE` reservation (units back to `AVAILABLE`); `InventoryReservationReleased`; audit `RESERVATION_RELEASED`.

## Out of scope
- Low-stock check (added in [[EPIC-006]]/12 (#136)).

## Acceptance criteria
- [ ] All acceptance criteria of the linked use cases are covered by automated tests (unit + Testcontainers integration); test names or comments cite the UC and criterion.
- [ ] No reservation or `RELEASED` -> acknowledged no-op (documented late case); `CONSUMED` -> DLT (TL-9).
- [ ] `available` increases by exactly the released quantity at the allocated locations.
- [ ] Errors are problem details with the codes of the use cases (api-conventions, phase-4 TL-1/TL-5); missing token -> `401`, wrong role -> `403`; warehouse scope and seller tenancy follow ADR-0017 (out of scope -> `404`/empty page).
- [ ] `./mvnw verify` passes (line coverage >= 75 %); `openapi.json` regenerated and committed (drift test green); CI green.
- [ ] Published events and audit entries go through the outbox in the business transaction and match `architecture/services/events.md` and the service's audit list; consumers deduplicate via the inbox and follow TL-9.

## Dependencies
- [[EPIC-006]]/09 (#104) — feat(inventory): reserve stock with warehouse selection

## Definition of done
- One PR for this issue only, description contains `Closes #<this issue>`; branch `feature/<issue-no>-release` (or `chore/...`).
- If a product decision is unclear or tests fail, comment on this issue instead of opening a PR.
