GitHub issue: #138

# feat(inventory): seller decides quarantine disposition

> Epic: [[EPIC-006]] · Proposed sprint: 8 · Phase: v1 · Parallel group: AV · Area: `backend:inventory-service`

## Goal
Sellers decide DISPOSE or RETURN_TO_SELLER for a quarantine lot; the decision is final.

## Related documents
- `architecture/use-cases/inventory/UC-INVENTORY-006.md` (UC-INVENTORY-006: Decide quarantine disposition)
- `architecture/services/inventory-service.md`
- `architecture/database/inventory-service.md`
- `architecture/services/events.md` (event contracts)
- `architecture/api-conventions.md`
- `services/catalog-service/README.md` (patterns to follow)
- `architecture/use-cases/phase-4-decisions.md` (binding; wins over older documents)

## Scope
- `POST /api/v1/quarantine-lots/{lotId}/decide` (**Idempotency-Key required**); `QuarantineDispositionDecided`; audit `QUARANTINE_DECISION_MADE`.

## Out of scope
- Disposal recording and return shipping.

## Acceptance criteria
- [ ] All acceptance criteria of the linked use cases are covered by automated tests (unit + Testcontainers integration); test names or comments cite the UC and criterion.
- [ ] Not `AWAITING_DECISION` -> `409 QUARANTINE_DECISION_ALREADY_MADE`.
- [ ] `RETURN_TO_SELLER` without full recipient (name, phone, e-mail, address) -> `422 RETURN_RECIPIENT_REQUIRED`.
- [ ] Status becomes `DISPOSAL_REQUESTED` or `RETURN_REQUESTED`.
- [ ] Errors are problem details with the codes of the use cases (api-conventions, phase-4 TL-1/TL-5); missing token -> `401`, wrong role -> `403`; warehouse scope and seller tenancy follow ADR-0017 (out of scope -> `404`/empty page).
- [ ] `./mvnw verify` passes (line coverage >= 75 %); `openapi.json` regenerated and committed (drift test green); CI green.
- [ ] Published events and audit entries go through the outbox in the business transaction and match `architecture/services/events.md` and the service's audit list; consumers deduplicate via the inbox and follow TL-9.

## Dependencies
- [[EPIC-006]]/05 (#92) — feat(inventory): quarantine lots from inspection rejections and lot views

## Definition of done
- One PR for this issue only, description contains `Closes #<this issue>`; branch `feature/<issue-no>-quarantine-decision` (or `chore/...`).
- If a product decision is unclear or tests fail, comment on this issue instead of opening a PR.
