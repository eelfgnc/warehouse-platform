GitHub issue: #148

# feat(inventory): stock adjustments (count correction, lost, found) and correction history

> Epic: [[EPIC-006]] · Proposed sprint: 9 · Phase: v1 · Parallel group: BA · Area: `backend:inventory-service`

## Goal
Managers correct stock with a reason; sellers see corrections as changes to the product total.

## Related documents
- `architecture/use-cases/inventory/UC-INVENTORY-008.md` (UC-INVENTORY-008: Adjust stock: count correction, lost, found)
- `architecture/use-cases/inventory/UC-INVENTORY-010.md` (UC-INVENTORY-010: View stock adjustments (staff view))
- `architecture/use-cases/inventory/UC-INVENTORY-001.md` (UC-INVENTORY-001: View stock totals and correction history (seller view))
- `architecture/services/inventory-service.md`
- `architecture/database/inventory-service.md`
- `architecture/services/events.md` (event contracts)
- `architecture/api-conventions.md`
- `services/catalog-service/README.md` (patterns to follow)
- `architecture/use-cases/phase-4-decisions.md` (binding; wins over older documents)

## Scope
- Migration `stock_adjustment`.
- `POST /api/v1/stock-adjustments` for `COUNT_CORRECTION`, `LOST`, `FOUND` (**Idempotency-Key required**; required staff-only `note`, optional `sellerNote` <= 500, PO-1/PO-4); `GET /api/v1/stock-adjustments` (+ detail; Manager, Admin).
- `GET /api/v1/stock-summaries/{productId}/adjustments` (seller history: delta, reason, time; no warehouse/location/actor; `sellerNote` not shown, TL-21).
- `StockAdjusted` (with `sellerNote`); audit.

## Out of scope
- `DAMAGED` ([[EPIC-006]]/17 (#151)).

## Decisions for this issue
Open points of the use cases decided here (phase-4 decision TL-28); do not decide differently without asking the orchestrator.

- UC-INVENTORY-008 OD-4: managers **may** adjust stock of an inactive product.

## Acceptance criteria
- [ ] All acceptance criteria of the linked use cases are covered by automated tests (unit + Testcontainers integration); test names or comments cite the UC and criterion.
- [ ] `COUNT_CORRECTION` on SERIALIZED -> `422 COUNT_CORRECTION_NOT_ALLOWED_FOR_SERIALIZED`.
- [ ] Available never negative (`422 NEGATIVE_STOCK_NOT_ALLOWED`); reserved stock protected (`422 RESERVED_STOCK_PROTECTED`).
- [ ] `FOUND` in another warehouse -> `422 UNIT_WAREHOUSE_MISMATCH` (PO-7); inactive location -> `422 INVALID_LOCATION`.
- [ ] Errors are problem details with the codes of the use cases (api-conventions, phase-4 TL-1/TL-5); missing token -> `401`, wrong role -> `403`; warehouse scope and seller tenancy follow ADR-0017 (out of scope -> `404`/empty page).
- [ ] `./mvnw verify` passes (line coverage >= 75 %); `openapi.json` regenerated and committed (drift test green); CI green.
- [ ] Published events and audit entries go through the outbox in the business transaction and match `architecture/services/events.md` and the service's audit list; consumers deduplicate via the inbox and follow TL-9.

## Dependencies
- [[EPIC-006]]/12 (#136) — feat(inventory): low-stock thresholds and detection

## Definition of done
- One PR for this issue only, description contains `Closes #<this issue>`; branch `feature/<issue-no>-adjustments` (or `chore/...`).
- If a product decision is unclear or tests fail, comment on this issue instead of opening a PR.
