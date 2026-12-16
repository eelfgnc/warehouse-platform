GitHub issue: #130

# feat(activity): notify sellers, applicants and admins about business events

> Epic: [[EPIC-009]] · Proposed sprint: 7 · Phase: v1 · Parallel group: AQ · Area: `backend:activity-service`

## Goal
Turn seller, inbound, inventory and fulfillment events into in-app notifications.

## Related documents
- `architecture/use-cases/activity/UC-ACTIVITY-004.md` (UC-ACTIVITY-004: Notify sellers, applicants and admins about business events)
- `architecture/services/activity-service.md`
- `architecture/database/activity-service.md`
- `architecture/adr/0015-audit-logging.md`
- `architecture/services/events.md` (event contracts)
- `architecture/api-conventions.md`
- `services/catalog-service/README.md` (patterns to follow)
- `architecture/use-cases/phase-4-decisions.md` (binding; wins over older documents)

## Scope
- Consumers for the events of the service-doc table (applications, receipt differences, completion, lots, disposal, low stock, `StockAdjusted` with `sellerNote` only, on hold, shipped).

## Out of scope
- None.

## Decisions for this issue
Open points of the use cases decided here (phase-4 decision TL-28); do not decide differently without asking the orchestrator.

- UC-ACTIVITY-004 template wording: English texts are defined in one message resource file in activity-service; each contains the content the UC requires (business number, product SKU, quantities/tracking as applicable). Wording may be refined later without contract change.

## Acceptance criteria
- [ ] All acceptance criteria of the linked use cases are covered by automated tests (unit + Testcontainers integration); test names or comments cite the UC and criterion.
- [ ] Seller notifications contain no warehouse/location data and never the staff-only `note` (PO-1).
- [ ] Duplicate events create one notification.
- [ ] Errors are problem details with the codes of the use cases (api-conventions, phase-4 TL-1/TL-5); missing token -> `401`, wrong role -> `403`; warehouse scope and seller tenancy follow ADR-0017 (out of scope -> `404`/empty page).
- [ ] `./mvnw verify` passes (line coverage >= 75 %); `openapi.json` regenerated and committed (drift test green); CI green.
- [ ] Published events and audit entries go through the outbox in the business transaction and match `architecture/services/events.md` and the service's audit list; consumers deduplicate via the inbox and follow TL-9.

## Dependencies
- [[EPIC-009]]/05 (#127) — feat(activity): notification store and read API

## Definition of done
- One PR for this issue only, description contains `Closes #<this issue>`; branch `feature/<issue-no>-business-notifications` (or `chore/...`).
- If a product decision is unclear or tests fail, comment on this issue instead of opening a PR.
