GitHub issue: #106

# feat(inventory): consume stock on picking and track packing/shipping (standard orders)

> Epic: [[EPIC-006]] · Proposed sprint: 5 · Phase: MVP · Parallel group: AD · Area: `backend:inventory-service`

## Goal
Decrease stock when a standard order is picked and track unit statuses through packing and shipping.

## Related documents
- `architecture/use-cases/inventory/UC-INVENTORY-016.md` (UC-INVENTORY-016: Consume stock on picking)
- `architecture/use-cases/inventory/UC-INVENTORY-017.md` (UC-INVENTORY-017: Track packing and shipping of units; complete return to seller)
- `architecture/services/inventory-service.md`
- `architecture/database/inventory-service.md`
- `architecture/services/events.md` (event contracts)
- `architecture/api-conventions.md`
- `services/catalog-service/README.md` (patterns to follow)
- `architecture/use-cases/phase-4-decisions.md` (binding; wins over older documents)

## Scope
- Consumers of `FulfillmentOrderPicked` (standard: `onHand` and `reserved` down at allocated locations, units `PICKED`, reservation `CONSUMED`), `FulfillmentOrderPacked` (units `PACKED`), `FulfillmentOrderShipped` (units `SHIPPED`).

## Out of scope
- Return-to-seller handling ([[EPIC-006]]/15 (#144)).

## Acceptance criteria
- [ ] All acceptance criteria of the linked use cases are covered by automated tests (unit + Testcontainers integration); test names or comments cite the UC and criterion.
- [ ] Pick without an `ACTIVE` reservation or unit in the wrong status -> DLT without retry, ERROR log (TL-9).
- [ ] Quantities never go negative; duplicates are no-ops.
- [ ] Errors are problem details with the codes of the use cases (api-conventions, phase-4 TL-1/TL-5); missing token -> `401`, wrong role -> `403`; warehouse scope and seller tenancy follow ADR-0017 (out of scope -> `404`/empty page).
- [ ] `./mvnw verify` passes (line coverage >= 75 %); `openapi.json` regenerated and committed (drift test green); CI green.
- [ ] Published events and audit entries go through the outbox in the business transaction and match `architecture/services/events.md` and the service's audit list; consumers deduplicate via the inbox and follow TL-9.

## Dependencies
- [[EPIC-006]]/10 (#105) — feat(inventory): release reservation on order cancellation

## Definition of done
- One PR for this issue only, description contains `Closes #<this issue>`; branch `feature/<issue-no>-consume-pick-pack-ship` (or `chore/...`).
- If a product decision is unclear or tests fail, comment on this issue instead of opening a PR.
