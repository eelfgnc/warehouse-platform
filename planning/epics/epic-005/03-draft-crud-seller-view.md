GitHub issue: #70

# feat(inbound): create, edit and view inbound shipment drafts (seller view)

> Epic: [[EPIC-005]] · Proposed sprint: 3 · Phase: MVP · Parallel group: M · Area: `backend:inbound-service`

## Goal
Sellers create and edit inbound shipment drafts and view their shipments without any warehouse data.

## Related documents
- `architecture/use-cases/inbound/UC-INBOUND-001.md` (UC-INBOUND-001: Create inbound shipment draft)
- `architecture/use-cases/inbound/UC-INBOUND-002.md` (UC-INBOUND-002: Edit inbound shipment draft)
- `architecture/use-cases/inbound/UC-INBOUND-006.md` (UC-INBOUND-006: View inbound shipments (seller view))
- `architecture/services/inbound-service.md`
- `architecture/database/inbound-service.md`
- `architecture/services/events.md` (event contracts)
- `architecture/api-conventions.md`
- `services/catalog-service/README.md` (patterns to follow)
- `architecture/use-cases/phase-4-decisions.md` (binding; wins over older documents)

## Scope
- Migrations for shipment, lines, packages (DB document); `IN-` numbers (ADR-0018).
- `POST /api/v1/inbound-shipments` (**Idempotency-Key required**), `PUT /{id}` (with `version`, only `DRAFT`), `GET` list (filters `status`, `q`, `createdFrom/To`; Admin with `sellerId`) and detail.
- Warehouse assignment = current default-for-inbound warehouse from the read model; response `shipTo` only.

## Out of scope
- Submit and cancel ([[EPIC-005]]/04 (#73)).

## Decisions for this issue
Open points of the use cases decided here (phase-4 decision TL-28); do not decide differently without asking the orchestrator.

- UC-INBOUND-006 OD-1: package receipt flags (`NOT_ARRIVED`, `DAMAGED_PACKAGING`) **are** shown in the seller detail (they contain no warehouse data).

## Acceptance criteria
- [ ] All acceptance criteria of the linked use cases are covered by automated tests (unit + Testcontainers integration); test names or comments cite the UC and criterion.
- [ ] No active default warehouse -> `422 NO_RECEIVING_WAREHOUSE`; inactive/foreign/unknown product -> `422 PRODUCT_INACTIVE` / `PRODUCT_NOT_FOUND`; duplicate product line -> `422 DUPLICATE_PRODUCT_LINE`.
- [ ] Limits TL-12 (100 lines, 50 packages, quantity 1-100 000, SERIALIZED <= 2 000 -> `TOO_MANY_UNITS`); past `expectedArrivalDate` -> `422 VALIDATION_FAILED` (PO-6).
- [ ] Seller responses and problem details contain no warehouse ID/code/name or location (schema test).
- [ ] No-change `PUT` -> nothing written (TL-7); missing `Idempotency-Key` -> `400 VALIDATION_FAILED` (TL-1).
- [ ] Errors are problem details with the codes of the use cases (api-conventions, phase-4 TL-1/TL-5); missing token -> `401`, wrong role -> `403`; warehouse scope and seller tenancy follow ADR-0017 (out of scope -> `404`/empty page).
- [ ] `./mvnw verify` passes (line coverage >= 75 %); `openapi.json` regenerated and committed (drift test green); CI green.
- [ ] Published events and audit entries go through the outbox in the business transaction and match `architecture/services/events.md` and the service's audit list; consumers deduplicate via the inbox and follow TL-9.

## Dependencies
- [[EPIC-005]]/02 (#67) — feat(inbound): product, warehouse and location read models with backfill

## Definition of done
- One PR for this issue only, description contains `Closes #<this issue>`; branch `feature/<issue-no>-draft-crud-seller-view` (or `chore/...`).
- If a product decision is unclear or tests fail, comment on this issue instead of opening a PR.
