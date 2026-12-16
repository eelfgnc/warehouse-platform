GitHub issue: #49

# feat(catalog): update, deactivate and reactivate products

> Epic: [[EPIC-002]] · Proposed sprint: 1 · Phase: MVP · Parallel group: D · Area: `backend:catalog-service`

## Goal
Sellers edit their products (also when inactive) and deactivate/reactivate them; Admins may deactivate/reactivate.

## Related documents
- `architecture/use-cases/catalog/UC-CATALOG-003.md` (UC-CATALOG-003: Update a product)
- `architecture/use-cases/catalog/UC-CATALOG-004.md` (UC-CATALOG-004: Deactivate or reactivate a product)
- `architecture/services/catalog-service.md`
- `architecture/database/catalog-service.md`
- `architecture/services/events.md` (event contracts)
- `architecture/api-conventions.md`
- `services/catalog-service/README.md` (patterns to follow)
- `architecture/use-cases/phase-4-decisions.md` (binding; wins over older documents)

## Scope
- `PUT /api/v1/products/{productId}` with required `version` (SKU editable, case-insensitive uniqueness).
- `POST .../deactivate`, `POST .../reactivate` (Seller own, Admin; optional `version`, TL-6).
- Events `ProductUpdated`, `ProductDeactivated`, `ProductReactivated`; audits `PRODUCT_UPDATED`, `PRODUCT_DEACTIVATED`, `PRODUCT_REACTIVATED`.

## Out of scope
- Setting the tracking-mode lock (UC-CATALOG-005).

## Acceptance criteria
- [ ] All acceptance criteria of the linked use cases are covered by automated tests (unit + Testcontainers integration); test names or comments cite the UC and criterion.
- [ ] Changing `trackingMode` of a locked product -> `422 TRACKING_MODE_LOCKED`; other fields stay editable.
- [ ] Stale `version` -> `409 CONCURRENT_MODIFICATION`; a no-change `PUT` writes nothing, publishes nothing, audits nothing and keeps `version` (TL-7).
- [ ] Deactivating an inactive / reactivating an active product -> `409 INVALID_STATE_TRANSITION`.
- [ ] Inactive products can still be updated.
- [ ] Errors are problem details with the codes of the use cases (api-conventions, phase-4 TL-1/TL-5); missing token -> `401`, wrong role -> `403`; warehouse scope and seller tenancy follow ADR-0017 (out of scope -> `404`/empty page).
- [ ] `./mvnw verify` passes (line coverage >= 75 %); `openapi.json` regenerated and committed (drift test green); CI green.
- [ ] Published events and audit entries go through the outbox in the business transaction and match `architecture/services/events.md` and the service's audit list; consumers deduplicate via the inbox and follow TL-9.

## Dependencies
- [[EPIC-002]]/01 (#48) — feat(catalog): create, list and view products

## Definition of done
- One PR for this issue only, description contains `Closes #<this issue>`; branch `feature/<issue-no>-product-update-deactivate` (or `chore/...`).
- If a product decision is unclear or tests fail, comment on this issue instead of opening a PR.
