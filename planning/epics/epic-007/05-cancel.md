GitHub issue: #102

# feat(fulfillment): seller and staff cancellation of standard orders

> Epic: [[EPIC-007]] · Proposed sprint: 5 · Phase: MVP · Parallel group: AA · Area: `backend:fulfillment-service`

## Goal
Sellers cancel until picking starts; managers/admins until picked, with a seller-visible reason code.

## Related documents
- `architecture/use-cases/fulfillment/UC-FULFILLMENT-003.md` (UC-FULFILLMENT-003: Cancel a standard fulfillment order)
- `architecture/services/fulfillment-service.md`
- `architecture/database/fulfillment-service.md`
- `architecture/services/events.md` (event contracts)
- `architecture/api-conventions.md`
- `services/catalog-service/README.md` (patterns to follow)
- `architecture/use-cases/phase-4-decisions.md` (binding; wins over older documents)

## Scope
- `POST /api/v1/fulfillment-orders/{id}/cancel` (Seller; optional `reason`) and `POST /api/v1/ops/fulfillment-orders/{id}/cancel` (Manager, Admin; `reasonCode` required from `ITEM_NOT_FOUND`, `ITEM_DAMAGED`, `SELLER_REQUEST`, `ADDRESS_ISSUE`, `OTHER` (TL-36), optional staff-only `note`).
- `FulfillmentOrderCancelled`; audit.

## Out of scope
- None.

## Acceptance criteria
- [ ] All acceptance criteria of the linked use cases are covered by automated tests (unit + Testcontainers integration); test names or comments cite the UC and criterion.
- [ ] Seller cancel after picking started -> `409 CANCELLATION_NOT_ALLOWED`; any cancel of a `RETURN_TO_SELLER` order -> `409 CANCELLATION_NOT_ALLOWED`.
- [ ] Staff `note` never in seller views or events.
- [ ] Errors are problem details with the codes of the use cases (api-conventions, phase-4 TL-1/TL-5); missing token -> `401`, wrong role -> `403`; warehouse scope and seller tenancy follow ADR-0017 (out of scope -> `404`/empty page).
- [ ] `./mvnw verify` passes (line coverage >= 75 %); `openapi.json` regenerated and committed (drift test green); CI green.
- [ ] Published events and audit entries go through the outbox in the business transaction and match `architecture/services/events.md` and the service's audit list; consumers deduplicate via the inbox and follow TL-9.

## Dependencies
- [[EPIC-007]]/04 (#99) — feat(fulfillment): reservation results, on-hold and retry

## Definition of done
- One PR for this issue only, description contains `Closes #<this issue>`; branch `feature/<issue-no>-cancel` (or `chore/...`).
- If a product decision is unclear or tests fail, comment on this issue instead of opening a PR.
