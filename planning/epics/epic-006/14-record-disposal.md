GitHub issue: #141

# feat(inventory): record quarantine disposal

> Epic: [[EPIC-006]] · Proposed sprint: 8 · Phase: v1 · Parallel group: AW · Area: `backend:inventory-service`

## Goal
Staff record that disposed goods are gone.

## Related documents
- `architecture/use-cases/inventory/UC-INVENTORY-007.md` (UC-INVENTORY-007: Record quarantine disposal)
- `architecture/services/inventory-service.md`
- `architecture/database/inventory-service.md`
- `architecture/services/events.md` (event contracts)
- `architecture/api-conventions.md`
- `services/catalog-service/README.md` (patterns to follow)
- `architecture/use-cases/phase-4-decisions.md` (binding; wins over older documents)

## Scope
- `POST /api/v1/ops/quarantine-lots/{lotId}/record-disposal` (Worker, Manager; **Idempotency-Key required**; optional staff-only `note` <= 500, TL-20); units `DISPOSED`; `QuarantineLotDisposed`; audit `QUARANTINE_DISPOSED`.

## Out of scope
- Disposal task (warehouse).

## Acceptance criteria
- [ ] All acceptance criteria of the linked use cases are covered by automated tests (unit + Testcontainers integration); test names or comments cite the UC and criterion.
- [ ] Not `DISPOSAL_REQUESTED` -> `409 LOT_NOT_AWAITING_DISPOSAL`.
- [ ] The note never reaches seller views or events.
- [ ] Errors are problem details with the codes of the use cases (api-conventions, phase-4 TL-1/TL-5); missing token -> `401`, wrong role -> `403`; warehouse scope and seller tenancy follow ADR-0017 (out of scope -> `404`/empty page).
- [ ] `./mvnw verify` passes (line coverage >= 75 %); `openapi.json` regenerated and committed (drift test green); CI green.
- [ ] Published events and audit entries go through the outbox in the business transaction and match `architecture/services/events.md` and the service's audit list; consumers deduplicate via the inbox and follow TL-9.

## Dependencies
- [[EPIC-006]]/13 (#138) — feat(inventory): seller decides quarantine disposition

## Definition of done
- One PR for this issue only, description contains `Closes #<this issue>`; branch `feature/<issue-no>-record-disposal` (or `chore/...`).
- If a product decision is unclear or tests fail, comment on this issue instead of opening a PR.
