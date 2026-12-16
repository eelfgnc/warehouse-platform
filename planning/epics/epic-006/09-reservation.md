GitHub issue: #104

# feat(inventory): reserve stock with warehouse selection

> Epic: [[EPIC-006]] · Proposed sprint: 5 · Phase: MVP · Parallel group: AB · Area: `backend:inventory-service`

## Goal
Reserve stock for new or retried standard orders in one warehouse chosen by the selection policy.

## Related documents
- `architecture/use-cases/inventory/UC-INVENTORY-014.md` (UC-INVENTORY-014: Reserve stock for a fulfillment order)
- `architecture/services/inventory-service.md`
- `architecture/database/inventory-service.md`
- `architecture/services/events.md` (event contracts)
- `architecture/api-conventions.md`
- `services/catalog-service/README.md` (patterns to follow)
- `architecture/use-cases/phase-4-decisions.md` (binding; wins over older documents)

## Scope
- Migrations for `reservation`, `reservation_allocation`, failed attempts.
- Consumer of `FulfillmentOrderCreated` (`STANDARD`; `RETURN_TO_SELLER` ignored) and `FulfillmentOrderReservationRetried`: selection policy (recipient country first, then most stock, then warehouse code), fewest locations, specific units for SERIALIZED; `InventoryReserved` with allocations (location codes) or `InventoryReservationFailed` with `shortages[]` (TL-32); audits.

## Out of scope
- Release and consumption.

## Decisions for this issue
Open points of the use cases decided here (phase-4 decision TL-28); do not decide differently without asking the orchestrator.

- UC-INVENTORY-014 OD-2: audits `INVENTORY_RESERVED` and `RESERVATION_FAILED` use `resourceType = FULFILLMENT_ORDER` and `resourceId` = order ID.

## Acceptance criteria
- [ ] All acceptance criteria of the linked use cases are covered by automated tests (unit + Testcontainers integration); test names or comments cite the UC and criterion.
- [ ] Never over-reserves under concurrency (two orders racing for the last unit: one reserved, one failed).
- [ ] Reservation idempotent per order ID; a retry after failure is a new attempt.
- [ ] Selection policy tests for each tie-breaker.
- [ ] Errors are problem details with the codes of the use cases (api-conventions, phase-4 TL-1/TL-5); missing token -> `401`, wrong role -> `403`; warehouse scope and seller tenancy follow ADR-0017 (out of scope -> `404`/empty page).
- [ ] `./mvnw verify` passes (line coverage >= 75 %); `openapi.json` regenerated and committed (drift test green); CI green.
- [ ] Published events and audit entries go through the outbox in the business transaction and match `architecture/services/events.md` and the service's audit list; consumers deduplicate via the inbox and follow TL-9.

## Dependencies
- [[EPIC-006]]/08 (#101) — feat(inventory): internal availability pre-check

## Definition of done
- One PR for this issue only, description contains `Closes #<this issue>`; branch `feature/<issue-no>-reservation` (or `chore/...`).
- If a product decision is unclear or tests fail, comment on this issue instead of opening a PR.
