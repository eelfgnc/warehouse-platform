GitHub issue: #79

# feat(inbound): staff view of inbound shipments and staff cancellation

> Epic: [[EPIC-005]] · Proposed sprint: 4 · Phase: MVP · Parallel group: R · Area: `backend:inbound-service`

## Goal
Warehouse staff list and view submitted shipments of their warehouses; managers cancel ones that will not arrive.

## Related documents
- `architecture/use-cases/inbound/UC-INBOUND-007.md` (UC-INBOUND-007: View inbound shipments (staff view))
- `architecture/use-cases/inbound/UC-INBOUND-005.md` (UC-INBOUND-005: Cancel submitted inbound shipment (staff))
- `architecture/services/inbound-service.md`
- `architecture/database/inbound-service.md`
- `architecture/services/events.md` (event contracts)
- `architecture/api-conventions.md`
- `services/catalog-service/README.md` (patterns to follow)
- `architecture/use-cases/phase-4-decisions.md` (binding; wins over older documents)

## Scope
- `GET /api/v1/ops/inbound-shipments` (filters `status`, `warehouseId`, `sellerId`, `q`, `expectedArrivalFrom/To`; default sort `expectedArrivalDate,asc`) and detail with warehouse/locations.
- `POST /api/v1/ops/inbound-shipments/{id}/cancel` (Manager, Admin): `reasonCode` required (`NOT_ARRIVED`, `SELLER_REQUEST`, `DAMAGED_IN_TRANSIT`, `OTHER`), optional staff-only `note` <= 1 000 (TL-33).

## Out of scope
- Receive/inspect/put away.

## Acceptance criteria
- [ ] All acceptance criteria of the linked use cases are covered by automated tests (unit + Testcontainers integration); test names or comments cite the UC and criterion.
- [ ] Staff never see `DRAFT` shipments; any staff action on a draft -> `404` (PO-8, TL-23).
- [ ] Out-of-scope shipment -> `404`; out-of-scope `warehouseId` filter -> empty page.
- [ ] The staff `note` never appears in seller views or events; the event carries `reasonCode`.
- [ ] Errors are problem details with the codes of the use cases (api-conventions, phase-4 TL-1/TL-5); missing token -> `401`, wrong role -> `403`; warehouse scope and seller tenancy follow ADR-0017 (out of scope -> `404`/empty page).
- [ ] `./mvnw verify` passes (line coverage >= 75 %); `openapi.json` regenerated and committed (drift test green); CI green.
- [ ] Published events and audit entries go through the outbox in the business transaction and match `architecture/services/events.md` and the service's audit list; consumers deduplicate via the inbox and follow TL-9.

## Dependencies
- [[EPIC-005]]/04 (#73) — feat(inbound): submit and seller-cancel inbound shipments

## Definition of done
- One PR for this issue only, description contains `Closes #<this issue>`; branch `feature/<issue-no>-staff-view-cancel` (or `chore/...`).
- If a product decision is unclear or tests fail, comment on this issue instead of opening a PR.
