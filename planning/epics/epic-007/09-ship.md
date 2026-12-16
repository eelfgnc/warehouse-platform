GitHub issue: #114

# feat(fulfillment): ship with carrier and tracking number

> Epic: [[EPIC-007]] · Proposed sprint: 6 · Phase: MVP · Parallel group: AH · Area: `backend:fulfillment-service`

## Goal
Staff mark a packed order shipped with carrier and tracking number.

## Related documents
- `architecture/use-cases/fulfillment/UC-FULFILLMENT-012.md` (UC-FULFILLMENT-012: Ship an order with carrier and tracking number)
- `architecture/services/fulfillment-service.md`
- `architecture/database/fulfillment-service.md`
- `architecture/services/events.md` (event contracts)
- `architecture/api-conventions.md`
- `services/catalog-service/README.md` (patterns to follow)
- `architecture/use-cases/phase-4-decisions.md` (binding; wins over older documents)

## Scope
- `POST /api/v1/ops/fulfillment-orders/{id}/ship` (**Idempotency-Key required**; from `PACKED`); `FulfillmentOrderShipped`; audit `ORDER_SHIPPED`.

## Out of scope
- None.

## Acceptance criteria
- [ ] All acceptance criteria of the linked use cases are covered by automated tests (unit + Testcontainers integration); test names or comments cite the UC and criterion.
- [ ] Missing tracking number -> `422 TRACKING_NUMBER_REQUIRED`; wrong state -> `409`.
- [ ] Seller detail shows carrier and tracking after shipping.
- [ ] Errors are problem details with the codes of the use cases (api-conventions, phase-4 TL-1/TL-5); missing token -> `401`, wrong role -> `403`; warehouse scope and seller tenancy follow ADR-0017 (out of scope -> `404`/empty page).
- [ ] `./mvnw verify` passes (line coverage >= 75 %); `openapi.json` regenerated and committed (drift test green); CI green.
- [ ] Published events and audit entries go through the outbox in the business transaction and match `architecture/services/events.md` and the service's audit list; consumers deduplicate via the inbox and follow TL-9.

## Dependencies
- [[EPIC-007]]/08 (#112) — feat(fulfillment): record packing with photos

## Definition of done
- One PR for this issue only, description contains `Closes #<this issue>`; branch `feature/<issue-no>-ship` (or `chore/...`).
- If a product decision is unclear or tests fail, comment on this issue instead of opening a PR.
