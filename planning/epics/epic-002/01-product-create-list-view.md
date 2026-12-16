GitHub issue: #48

# feat(catalog): create, list and view products

> Epic: [[EPIC-002]] · Proposed sprint: 1 · Phase: MVP · Parallel group: C · Area: `backend:catalog-service`

## Goal
Sellers create products and sellers/staff list and view them, with the product published as an event.

## Related documents
- `architecture/use-cases/catalog/UC-CATALOG-001.md` (UC-CATALOG-001: Create a product)
- `architecture/use-cases/catalog/UC-CATALOG-002.md` (UC-CATALOG-002: List and view products)
- `architecture/services/catalog-service.md`
- `architecture/database/catalog-service.md`
- `architecture/services/events.md` (event contracts)
- `architecture/api-conventions.md`
- `services/catalog-service/README.md` (patterns to follow)
- `architecture/use-cases/phase-4-decisions.md` (binding; wins over older documents)

## Scope
- First product migration (`product` table, `pg_trgm`) exactly as in the catalog DB document.
- `POST /api/v1/products` (Seller; `Idempotency-Key` accepted, not required), `GET /api/v1/products` (filters `q`, `sku`, `active`, `trackingMode`; staff also `sellerId`; sort `sku`, `name`, `createdAt`, `updatedAt`, default `createdAt,desc`), `GET /api/v1/products/{productId}`.
- `ProductCreated` with the `ProductSnapshot` of `events.md` (includes `barcode`, not `description`; TL-8) through the outbox; audit `PRODUCT_CREATED`.

## Out of scope
- Update, deactivate/reactivate ([[EPIC-002]]/02 (#49)).
- Tracking-mode lock (UC-CATALOG-005).

## Acceptance criteria
- [ ] All acceptance criteria of the linked use cases are covered by automated tests (unit + Testcontainers integration); test names or comments cite the UC and criterion.
- [ ] SKU is unique per seller case-insensitively: a second `abc-1` after `ABC-1` -> `409 DUPLICATE_SKU`; another seller may use the same SKU.
- [ ] Weight and all dimensions are required; field rule violations -> `422 VALIDATION_FAILED` with `errors[]` (TL-1).
- [ ] A seller lists and reads only own products (another seller's product ID -> `404`); a `sellerId` filter sent by a seller is ignored or rejected as the UC states; Worker/Manager/Admin read all products.
- [ ] `ProductCreated` is published exactly once per product with the snapshot fields of `events.md`.
- [ ] Errors are problem details with the codes of the use cases (api-conventions, phase-4 TL-1/TL-5); missing token -> `401`, wrong role -> `403`; warehouse scope and seller tenancy follow ADR-0017 (out of scope -> `404`/empty page).
- [ ] `./mvnw verify` passes (line coverage >= 75 %); `openapi.json` regenerated and committed (drift test green); CI green.
- [ ] Published events and audit entries go through the outbox in the business transaction and match `architecture/services/events.md` and the service's audit list; consumers deduplicate via the inbox and follow TL-9.

## Dependencies
- #25 — fix(catalog): reference implementation review follow-ups

## Definition of done
- One PR for this issue only, description contains `Closes #<this issue>`; branch `feature/<issue-no>-product-create-list-view` (or `chore/...`).
- If a product decision is unclear or tests fail, comment on this issue instead of opening a PR.
