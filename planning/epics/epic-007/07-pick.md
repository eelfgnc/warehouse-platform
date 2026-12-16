GitHub issue: #110

# feat(fulfillment): confirm picking

> Epic: [[EPIC-007]] · Proposed sprint: 6 · Phase: MVP · Parallel group: AF · Area: `backend:fulfillment-service`

## Goal
Staff confirm picking exactly against the pick list.

## Related documents
- `architecture/use-cases/fulfillment/UC-FULFILLMENT-010.md` (UC-FULFILLMENT-010: Confirm picking of an order)
- `architecture/services/fulfillment-service.md`
- `architecture/database/fulfillment-service.md`
- `architecture/services/events.md` (event contracts)
- `architecture/api-conventions.md`
- `services/catalog-service/README.md` (patterns to follow)
- `architecture/use-cases/phase-4-decisions.md` (binding; wins over older documents)

## Scope
- `POST /api/v1/ops/fulfillment-orders/{id}/pick` (**Idempotency-Key required**; from `READY_FOR_PICKING` or `PICKING`); `FulfillmentOrderPicked`; audit `ORDER_PICKED`.

## Out of scope
- None.

## Acceptance criteria
- [ ] All acceptance criteria of the linked use cases are covered by automated tests (unit + Testcontainers integration); test names or comments cite the UC and criterion.
- [ ] Quantities per location and SERIALIZED barcodes must match exactly (case-sensitive after trim, TL-14), else `422 PICK_MISMATCH`.
- [ ] Wrong state -> `409 INVALID_STATE_TRANSITION`.
- [ ] Errors are problem details with the codes of the use cases (api-conventions, phase-4 TL-1/TL-5); missing token -> `401`, wrong role -> `403`; warehouse scope and seller tenancy follow ADR-0017 (out of scope -> `404`/empty page).
- [ ] `./mvnw verify` passes (line coverage >= 75 %); `openapi.json` regenerated and committed (drift test green); CI green.
- [ ] Published events and audit entries go through the outbox in the business transaction and match `architecture/services/events.md` and the service's audit list; consumers deduplicate via the inbox and follow TL-9.

## Dependencies
- [[EPIC-007]]/06 (#107) — feat(fulfillment): staff order views and picking started from tasks

## Definition of done
- One PR for this issue only, description contains `Closes #<this issue>`; branch `feature/<issue-no>-pick` (or `chore/...`).
- If a product decision is unclear or tests fail, comment on this issue instead of opening a PR.
