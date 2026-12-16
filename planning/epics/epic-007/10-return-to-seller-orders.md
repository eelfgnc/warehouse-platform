GitHub issue: #137

# feat(fulfillment): create return-to-seller orders from quarantine decisions

> Epic: [[EPIC-007]] · Proposed sprint: 8 · Phase: v1 · Parallel group: AU · Area: `backend:fulfillment-service`

## Goal
Create an RS- order ready for picking when a seller decides to get quarantined goods back.

## Related documents
- `architecture/use-cases/fulfillment/UC-FULFILLMENT-007.md` (UC-FULFILLMENT-007: Create a return-to-seller order from a quarantine decision)
- `architecture/services/fulfillment-service.md`
- `architecture/database/fulfillment-service.md`
- `architecture/services/events.md` (event contracts)
- `architecture/api-conventions.md`
- `services/catalog-service/README.md` (patterns to follow)
- `architecture/use-cases/phase-4-decisions.md` (binding; wins over older documents)

## Scope
- Consumer of `QuarantineDispositionDecided` (`RETURN_TO_SELLER`): `RS-` order, recipient from the decision, pick list = lot location/units, status `READY_FOR_PICKING`; publish `FulfillmentOrderCreated` + `FulfillmentOrderReadyForPicking`; audit `RETURN_TO_SELLER_ORDER_CREATED`.

## Out of scope
- None.

## Acceptance criteria
- [ ] All acceptance criteria of the linked use cases are covered by automated tests (unit + Testcontainers integration); test names or comments cite the UC and criterion.
- [ ] Created also for deactivated products (TL-20).
- [ ] Duplicate decision event creates one order.
- [ ] Pick/pack/ship work for `RS-` orders; cancellation -> `409 CANCELLATION_NOT_ALLOWED`.
- [ ] Errors are problem details with the codes of the use cases (api-conventions, phase-4 TL-1/TL-5); missing token -> `401`, wrong role -> `403`; warehouse scope and seller tenancy follow ADR-0017 (out of scope -> `404`/empty page).
- [ ] `./mvnw verify` passes (line coverage >= 75 %); `openapi.json` regenerated and committed (drift test green); CI green.
- [ ] Published events and audit entries go through the outbox in the business transaction and match `architecture/services/events.md` and the service's audit list; consumers deduplicate via the inbox and follow TL-9.

## Dependencies
- [[EPIC-007]]/09 (#114) — feat(fulfillment): ship with carrier and tracking number

## Definition of done
- One PR for this issue only, description contains `Closes #<this issue>`; branch `feature/<issue-no>-return-to-seller-orders` (or `chore/...`).
- If a product decision is unclear or tests fail, comment on this issue instead of opening a PR.
