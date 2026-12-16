GitHub issue: #53

# feat(frontend): seller product list, detail and form

> Epic: [[EPIC-011]] · Proposed sprint: 1 · Phase: MVP · Parallel group: E · Area: `frontend`

## Goal
Sellers manage products: list, detail, create, edit, deactivate/reactivate.

## Related documents
- `architecture/use-cases/catalog/UC-CATALOG-001.md` (UC-CATALOG-001: Create a product)
- `architecture/use-cases/catalog/UC-CATALOG-002.md` (UC-CATALOG-002: List and view products)
- `architecture/use-cases/catalog/UC-CATALOG-003.md` (UC-CATALOG-003: Update a product)
- `architecture/use-cases/catalog/UC-CATALOG-004.md` (UC-CATALOG-004: Deactivate or reactivate a product)
- `frontend/README.md`
- `architecture/use-cases/phase-4-decisions.md` (binding; wins over older documents)

## Scope
- Product list (filters, sorting), detail, create/edit form (tracking mode disabled when locked), deactivate/reactivate actions; staff read-only product list for Worker/Manager/Admin.

## Out of scope
- None.

## Acceptance criteria
- [ ] The flows of the linked use cases work as described (UI part), including their error flows.
- [ ] `409 DUPLICATE_SKU` and `422 TRACKING_MODE_LOCKED` mapped to the right fields.
- [ ] Built with Mantine 9, the shared `DataTable` wrapper and @mantine/form (ADR-0016); TanStack Query for server state; all UI text in English.
- [ ] Types come from the committed `openapi.json` of the service (`npm run generate:api` leaves the tree clean); component tests mock the API layer, so no running backend is needed.
- [ ] Problem-details errors are shown with friendly messages per error code; `errors[]` map to form fields; loading, empty and error states use the shared components.
- [ ] `npm run lint`, `npm run typecheck`, `npm test` (coverage >= 75 %) and `npm run build` pass; CI green.
- [ ] Seller screens never show warehouse or location data (ADR-0017 C).

## Dependencies
- [[EPIC-002]]/02 (#49) — feat(catalog): update, deactivate and reactivate products
- [[EPIC-010]]/01 (#51) — feat(frontend): shared DataTable wrapper, list patterns and problem-details handling

## Definition of done
- One PR for this issue only, description contains `Closes #<this issue>`; branch `feature/<issue-no>-products` (or `chore/...`).
- If a product decision is unclear or tests fail, comment on this issue instead of opening a PR.
