GitHub issue: #101

# feat(inventory): internal availability pre-check

> Epic: [[EPIC-006]] · Proposed sprint: 5 · Phase: MVP · Parallel group: AA · Area: `backend:inventory-service`

## Goal
Answer synchronously whether one warehouse can ship all lines of an order, without warehouse data.

## Related documents
- `architecture/use-cases/inventory/UC-INVENTORY-011.md` (UC-INVENTORY-011: Check availability for a fulfillment order (internal pre-check))
- `architecture/services/inventory-service.md`
- `architecture/database/inventory-service.md`
- `architecture/services/events.md` (event contracts)
- `architecture/api-conventions.md`
- `services/catalog-service/README.md` (patterns to follow)
- `architecture/use-cases/phase-4-decisions.md` (binding; wins over older documents)

## Scope
- `POST /internal/v1/availability-checks`: forwarded `SELLER` token (`sellerId` optional, must match) or `ADMIN`/`SERVICE` with `sellerId` required; response `fulfillable`, `shortages[]` exactly per TL-32.

## Out of scope
- Reservation ([[EPIC-006]]/09 (#104)).

## Acceptance criteria
- [ ] All acceptance criteria of the linked use cases are covered by automated tests (unit + Testcontainers integration); test names or comments cite the UC and criterion.
- [ ] Shortage reasons `PRODUCT_INACTIVE`, `INSUFFICIENT_STOCK`, `NOT_IN_SINGLE_WAREHOUSE` follow TL-32 precedence.
- [ ] Only active `STORAGE` locations count; no write happens (read-only).
- [ ] Max 100 lines, quantity 1-100 000 (TL-12).
- [ ] Errors are problem details with the codes of the use cases (api-conventions, phase-4 TL-1/TL-5); missing token -> `401`, wrong role -> `403`; warehouse scope and seller tenancy follow ADR-0017 (out of scope -> `404`/empty page).
- [ ] `./mvnw verify` passes (line coverage >= 75 %); `openapi.json` regenerated and committed (drift test green); CI green.

## Dependencies
- [[EPIC-006]]/03 (#80) — feat(inventory): stock items, inventory units and stock on put away

## Definition of done
- One PR for this issue only, description contains `Closes #<this issue>`; branch `feature/<issue-no>-availability-check` (or `chore/...`).
- If a product decision is unclear or tests fail, comment on this issue instead of opening a PR.
