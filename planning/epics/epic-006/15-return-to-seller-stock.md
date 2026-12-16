GitHub issue: #144

# feat(inventory): pick, pack and ship handling for return-to-seller orders

> Epic: [[EPIC-006]] · Proposed sprint: 8 · Phase: v1 · Parallel group: AX · Area: `backend:inventory-service`

## Goal
Remove quarantined goods when a return-to-seller order is picked and complete the lot when it ships.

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
- `FulfillmentOrderPicked` of type `RETURN_TO_SELLER`: remove goods from the lot location, units `PICKED`.
- `FulfillmentOrderShipped` of that type: units `RETURNED_TO_SELLER`, lot `RETURNED` with carrier/tracking; `QuarantineLotReturned`; audit `QUARANTINE_RETURNED`.

## Out of scope
- Return order creation (fulfillment).

## Acceptance criteria
- [ ] All acceptance criteria of the linked use cases are covered by automated tests (unit + Testcontainers integration); test names or comments cite the UC and criterion.
- [ ] Lot counts in occupancy drop once picked.
- [ ] Duplicates no-op; impossible states -> DLT (TL-9).
- [ ] Errors are problem details with the codes of the use cases (api-conventions, phase-4 TL-1/TL-5); missing token -> `401`, wrong role -> `403`; warehouse scope and seller tenancy follow ADR-0017 (out of scope -> `404`/empty page).
- [ ] `./mvnw verify` passes (line coverage >= 75 %); `openapi.json` regenerated and committed (drift test green); CI green.
- [ ] Published events and audit entries go through the outbox in the business transaction and match `architecture/services/events.md` and the service's audit list; consumers deduplicate via the inbox and follow TL-9.

## Dependencies
- [[EPIC-006]]/13 (#138) — feat(inventory): seller decides quarantine disposition
- [[EPIC-006]]/11 (#106) — feat(inventory): consume stock on picking and track packing/shipping (standard orders)

## Definition of done
- One PR for this issue only, description contains `Closes #<this issue>`; branch `feature/<issue-no>-return-to-seller-stock` (or `chore/...`).
- If a product decision is unclear or tests fail, comment on this issue instead of opening a PR.
