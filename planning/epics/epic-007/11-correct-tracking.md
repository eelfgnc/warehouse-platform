GitHub issue: #149

# feat(fulfillment): correct carrier and tracking number of a shipped order

> Epic: [[EPIC-007]] · Proposed sprint: 9 · Phase: v1 · Parallel group: BA · Area: `backend:fulfillment-service`

## Goal
Managers/Admins fix a wrong tracking number after shipping.

## Related documents
- `architecture/use-cases/fulfillment/UC-FULFILLMENT-014.md` (UC-FULFILLMENT-014: Correct carrier and tracking number of a shipped order)
- `architecture/services/fulfillment-service.md`
- `architecture/database/fulfillment-service.md`
- `architecture/services/events.md` (event contracts)
- `architecture/api-conventions.md`
- `services/catalog-service/README.md` (patterns to follow)
- `architecture/use-cases/phase-4-decisions.md` (binding; wins over older documents)

## Scope
- `POST /api/v1/ops/fulfillment-orders/{id}/correct-tracking` (`version` required); audit `ORDER_TRACKING_CORRECTED` with old and new values; no business event (PO-3).

## Out of scope
- None.

## Acceptance criteria
- [ ] All acceptance criteria of the linked use cases are covered by automated tests (unit + Testcontainers integration); test names or comments cite the UC and criterion.
- [ ] Only `SHIPPED` `STANDARD` orders; `RETURN_TO_SELLER` -> `409 INVALID_STATE_TRANSITION` (TL-29).
- [ ] Stale `version` -> `409 CONCURRENT_MODIFICATION`.
- [ ] Errors are problem details with the codes of the use cases (api-conventions, phase-4 TL-1/TL-5); missing token -> `401`, wrong role -> `403`; warehouse scope and seller tenancy follow ADR-0017 (out of scope -> `404`/empty page).
- [ ] `./mvnw verify` passes (line coverage >= 75 %); `openapi.json` regenerated and committed (drift test green); CI green.
- [ ] Published events and audit entries go through the outbox in the business transaction and match `architecture/services/events.md` and the service's audit list; consumers deduplicate via the inbox and follow TL-9.

## Dependencies
- [[EPIC-007]]/09 (#114) — feat(fulfillment): ship with carrier and tracking number

## Definition of done
- One PR for this issue only, description contains `Closes #<this issue>`; branch `feature/<issue-no>-correct-tracking` (or `chore/...`).
- If a product decision is unclear or tests fail, comment on this issue instead of opening a PR.
