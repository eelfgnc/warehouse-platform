GitHub issue: #57

# feat(catalog): internal product snapshot endpoint for backfill

> Epic: [[EPIC-002]] · Proposed sprint: 2 · Phase: MVP · Parallel group: G · Area: `backend:catalog-service`

## Goal
Serve paginated product snapshots so inbound, inventory and fulfillment can (re)build their read models.

## Related documents
- `architecture/use-cases/catalog/UC-CATALOG-006.md` (UC-CATALOG-006: Serve product snapshots for read-model backfill)
- `architecture/services/catalog-service.md`
- `architecture/database/catalog-service.md`
- `architecture/services/events.md` (event contracts)
- `architecture/api-conventions.md`
- `services/catalog-service/README.md` (patterns to follow)
- `architecture/use-cases/phase-4-decisions.md` (binding; wins over older documents)

## Scope
- `GET /internal/v1/products` (role `SERVICE` only, TL-4), filter `updatedFrom`, stable order, page size per api-conventions; item = `ProductSnapshot` of `events.md`.
- Not routed by the gateway (`/internal/**`).

## Out of scope
- Consumers' backfill logic (their read-model issues).

## Acceptance criteria
- [ ] All acceptance criteria of the linked use cases are covered by automated tests (unit + Testcontainers integration); test names or comments cite the UC and criterion.
- [ ] A `SERVICE` token gets all sellers' products; `SELLER`, staff and `ADMIN` tokens -> `403`.
- [ ] `updatedFrom` returns only products updated at or after the instant; paging visits every product once.
- [ ] Errors are problem details with the codes of the use cases (api-conventions, phase-4 TL-1/TL-5); missing token -> `401`, wrong role -> `403`; warehouse scope and seller tenancy follow ADR-0017 (out of scope -> `404`/empty page).
- [ ] `./mvnw verify` passes (line coverage >= 75 %); `openapi.json` regenerated and committed (drift test green); CI green.

## Dependencies
- [[EPIC-002]]/01 (#48) — feat(catalog): create, list and view products

## Definition of done
- One PR for this issue only, description contains `Closes #<this issue>`; branch `feature/<issue-no>-product-backfill-endpoint` (or `chore/...`).
- If a product decision is unclear or tests fail, comment on this issue instead of opening a PR.
