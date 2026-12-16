GitHub issue: #95

# feat(inventory): seller stock summaries and serialized units

> Epic: [[EPIC-006]] · Proposed sprint: 5 · Phase: MVP · Parallel group: Y · Area: `backend:inventory-service`

## Goal
Sellers see per-product stock totals and their serialized units without warehouse data.

## Related documents
- `architecture/use-cases/inventory/UC-INVENTORY-001.md` (UC-INVENTORY-001: View stock totals and correction history (seller view))
- `architecture/use-cases/inventory/UC-INVENTORY-002.md` (UC-INVENTORY-002: View own serialized units (seller view))
- `architecture/services/inventory-service.md`
- `architecture/database/inventory-service.md`
- `architecture/services/events.md` (event contracts)
- `architecture/api-conventions.md`
- `services/catalog-service/README.md` (patterns to follow)
- `architecture/use-cases/phase-4-decisions.md` (binding; wins over older documents)

## Scope
- `GET /api/v1/stock-summaries` (+ `/{productId}`; filters `productId`, `lowStock`, `q`; inactive products listed with `active`, TL-20), `GET /api/v1/inventory-units` (+ detail with status history).

## Out of scope
- Correction history `/stock-summaries/{productId}/adjustments` ([[EPIC-006]]/16 (#148)); thresholds ([[EPIC-006]]/12 (#136)).

## Decisions for this issue
Open points of the use cases decided here (phase-4 decision TL-28); do not decide differently without asking the orchestrator.

- UC-INVENTORY-002 OD-1: the unit history shows the cause **type** only (e.g. `FULFILLMENT_ORDER`), no business number, in v1.

## Acceptance criteria
- [ ] All acceptance criteria of the linked use cases are covered by automated tests (unit + Testcontainers integration); test names or comments cite the UC and criterion.
- [ ] `onHand` excludes quarantined and picked goods; `quarantined` shown separately.
- [ ] Totals aggregate all warehouses; no warehouse/location field anywhere in the schema.
- [ ] Admin needs `sellerId`; other sellers' data -> `404`/empty.
- [ ] Errors are problem details with the codes of the use cases (api-conventions, phase-4 TL-1/TL-5); missing token -> `401`, wrong role -> `403`; warehouse scope and seller tenancy follow ADR-0017 (out of scope -> `404`/empty page).
- [ ] `./mvnw verify` passes (line coverage >= 75 %); `openapi.json` regenerated and committed (drift test green); CI green.
- [ ] Published events and audit entries go through the outbox in the business transaction and match `architecture/services/events.md` and the service's audit list; consumers deduplicate via the inbox and follow TL-9.

## Dependencies
- [[EPIC-006]]/05 (#92) — feat(inventory): quarantine lots from inspection rejections and lot views

## Definition of done
- One PR for this issue only, description contains `Closes #<this issue>`; branch `feature/<issue-no>-seller-stock-views` (or `chore/...`).
- If a product decision is unclear or tests fail, comment on this issue instead of opening a PR.
