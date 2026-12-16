GitHub issue: #93

# feat(fulfillment): product read model with backfill

> Epic: [[EPIC-007]] · Proposed sprint: 5 · Phase: MVP · Parallel group: X · Area: `backend:fulfillment-service`

## Goal
Keep the product read model used to validate order lines.

## Related documents
- `architecture/use-cases/fulfillment/UC-FULFILLMENT-013.md` (UC-FULFILLMENT-013: Keep the product read model up to date)
- `architecture/services/fulfillment-service.md`
- `architecture/database/fulfillment-service.md`
- `architecture/services/events.md` (event contracts)
- `architecture/api-conventions.md`
- `services/catalog-service/README.md` (patterns to follow)
- `architecture/use-cases/phase-4-decisions.md` (binding; wins over older documents)

## Scope
- Read-model table, consumer of `catalog.product.events`, backfill from `/internal/v1/products` (role `SERVICE`).

## Out of scope
- None.

## Decisions for this issue
Open points of the use cases decided here (phase-4 decision TL-28); do not decide differently without asking the orchestrator.

- Backfill trigger (open in UC-INBOUND-011 OD-1 / UC-INVENTORY-019 OD-1): on application start, each read-model table that is **empty** is filled from the owner's `/internal/v1/...` endpoint (paginated, client-credentials token with role `SERVICE`). A manual re-run is done by setting `READ_MODEL_BACKFILL=force` and restarting; no new HTTP endpoint is added. Documented in the service README.

## Acceptance criteria
- [ ] All acceptance criteria of the linked use cases are covered by automated tests (unit + Testcontainers integration); test names or comments cite the UC and criterion.
- [ ] Out-of-order and duplicate events leave the newest state.
- [ ] Empty table is backfilled on start-up.
- [ ] Errors are problem details with the codes of the use cases (api-conventions, phase-4 TL-1/TL-5); missing token -> `401`, wrong role -> `403`; warehouse scope and seller tenancy follow ADR-0017 (out of scope -> `404`/empty page).
- [ ] `./mvnw verify` passes (line coverage >= 75 %); `openapi.json` regenerated and committed (drift test green); CI green.

## Dependencies
- [[EPIC-007]]/01 (#88) — feat(fulfillment): fulfillment-service technical skeleton and compose profile
- Contract only (not blocking; stub it in tests): [[EPIC-002]]/04 (#57) — feat(catalog): internal product snapshot endpoint for backfill

## Definition of done
- One PR for this issue only, description contains `Closes #<this issue>`; branch `feature/<issue-no>-product-read-model` (or `chore/...`).
- If a product decision is unclear or tests fail, comment on this issue instead of opening a PR.
