GitHub issue: #136

# feat(inventory): low-stock thresholds and detection

> Epic: [[EPIC-006]] · Proposed sprint: 8 · Phase: v1 · Parallel group: AU · Area: `backend:inventory-service`

## Goal
Sellers set per-product thresholds; inventory detects crossings on every change of available stock.

## Related documents
- `architecture/use-cases/inventory/UC-INVENTORY-004.md` (UC-INVENTORY-004: Manage low-stock thresholds)
- `architecture/use-cases/inventory/UC-INVENTORY-018.md` (UC-INVENTORY-018: Detect low stock on stock changes)
- `architecture/services/inventory-service.md`
- `architecture/database/inventory-service.md`
- `architecture/services/events.md` (event contracts)
- `architecture/api-conventions.md`
- `services/catalog-service/README.md` (patterns to follow)
- `architecture/use-cases/phase-4-decisions.md` (binding; wins over older documents)

## Scope
- `GET /api/v1/low-stock-thresholds`, `PUT/DELETE /{productId}` (also inactive products, TL-20); audit `LOW_STOCK_THRESHOLD_CHANGED`.
- Recalculate the seller's total available per product on every `available` change (put away, reserve, release, adjustment, move-neutral) and publish `LowStockDetected` / `LowStockResolved` once per crossing; `lowStock` and threshold in stock summaries.

## Out of scope
- Notifications (activity-service).

## Decisions for this issue
Open points of the use cases decided here (phase-4 decision TL-28); do not decide differently without asking the orchestrator.

- UC-INVENTORY-004 OD-2: `DELETE` has no body and no `version` (no optimistic locking on delete).

## Acceptance criteria
- [ ] All acceptance criteria of the linked use cases are covered by automated tests (unit + Testcontainers integration); test names or comments cite the UC and criterion.
- [ ] Setting/raising a threshold above the current total fires `LowStockDetected` immediately.
- [ ] No second alert until `LowStockResolved`.
- [ ] Inactive products accept thresholds.
- [ ] Errors are problem details with the codes of the use cases (api-conventions, phase-4 TL-1/TL-5); missing token -> `401`, wrong role -> `403`; warehouse scope and seller tenancy follow ADR-0017 (out of scope -> `404`/empty page).
- [ ] `./mvnw verify` passes (line coverage >= 75 %); `openapi.json` regenerated and committed (drift test green); CI green.
- [ ] Published events and audit entries go through the outbox in the business transaction and match `architecture/services/events.md` and the service's audit list; consumers deduplicate via the inbox and follow TL-9.

## Dependencies
- [[EPIC-006]]/11 (#106) — feat(inventory): consume stock on picking and track packing/shipping (standard orders)

## Definition of done
- One PR for this issue only, description contains `Closes #<this issue>`; branch `feature/<issue-no>-low-stock` (or `chore/...`).
- If a product decision is unclear or tests fail, comment on this issue instead of opening a PR.
