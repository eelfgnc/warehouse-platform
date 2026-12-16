GitHub issue: #73

# feat(inbound): submit and seller-cancel inbound shipments

> Epic: [[EPIC-005]] · Proposed sprint: 3 · Phase: MVP · Parallel group: N · Area: `backend:inbound-service`

## Goal
Sellers submit a draft (tracking-mode snapshot, warehouse switch if inactive) or cancel before receiving.

## Related documents
- `architecture/use-cases/inbound/UC-INBOUND-003.md` (UC-INBOUND-003: Submit inbound shipment)
- `architecture/use-cases/inbound/UC-INBOUND-004.md` (UC-INBOUND-004: Cancel inbound shipment (seller))
- `architecture/services/inbound-service.md`
- `architecture/database/inbound-service.md`
- `architecture/services/events.md` (event contracts)
- `architecture/api-conventions.md`
- `services/catalog-service/README.md` (patterns to follow)
- `architecture/use-cases/phase-4-decisions.md` (binding; wins over older documents)

## Scope
- `POST /api/v1/inbound-shipments/{id}/submit`, `POST .../cancel` (`reason` optional, PO-4).
- Events `InboundShipmentSubmitted` (with per-line `trackingMode` snapshot), `InboundShipmentCancelled`; audits.

## Out of scope
- Staff cancellation ([[EPIC-005]]/05 (#79)).

## Decisions for this issue
Open points of the use cases decided here (phase-4 decision TL-28); do not decide differently without asking the orchestrator.

- UC-INBOUND-003 OD-2: no `shipToChanged` flag and no notification; the submit response returns the current `shipTo` and the UI compares it with the previous one.

## Acceptance criteria
- [ ] All acceptance criteria of the linked use cases are covered by automated tests (unit + Testcontainers integration); test names or comments cite the UC and criterion.
- [ ] Submit without `expectedArrivalDate` -> `422 EXPECTED_ARRIVAL_DATE_REQUIRED`; past date -> `422` (PO-6); missing lines/packages -> `422 VALIDATION_FAILED`.
- [ ] Draft whose warehouse became inactive moves to the current default at submit and returns the new `shipTo`.
- [ ] Cancel allowed in `DRAFT` and `SUBMITTED` only, else `409 INVALID_STATE_TRANSITION`.
- [ ] Errors are problem details with the codes of the use cases (api-conventions, phase-4 TL-1/TL-5); missing token -> `401`, wrong role -> `403`; warehouse scope and seller tenancy follow ADR-0017 (out of scope -> `404`/empty page).
- [ ] `./mvnw verify` passes (line coverage >= 75 %); `openapi.json` regenerated and committed (drift test green); CI green.
- [ ] Published events and audit entries go through the outbox in the business transaction and match `architecture/services/events.md` and the service's audit list; consumers deduplicate via the inbox and follow TL-9.

## Dependencies
- [[EPIC-005]]/03 (#70) — feat(inbound): create, edit and view inbound shipment drafts (seller view)

## Definition of done
- One PR for this issue only, description contains `Closes #<this issue>`; branch `feature/<issue-no>-submit-cancel` (or `chore/...`).
- If a product decision is unclear or tests fail, comment on this issue instead of opening a PR.
