GitHub issue: #125

# feat(warehouse): picking, packing and disposal tasks from events

> Epic: [[EPIC-004]] · Proposed sprint: 7 · Phase: v1 · Parallel group: AP · Area: `backend:warehouse-service`

## Goal
Open and close tasks from fulfillment order and quarantine lot events.

## Related documents
- `architecture/use-cases/warehouse/UC-WAREHOUSE-023.md` (UC-WAREHOUSE-023: Open and close tasks from fulfillment order events)
- `architecture/use-cases/warehouse/UC-WAREHOUSE-024.md` (UC-WAREHOUSE-024: Open and close disposal tasks from quarantine lot events)
- `architecture/services/warehouse-service.md`
- `architecture/database/warehouse-service.md`
- `architecture/adr/0017-warehouse-scoped-staff-and-staff-management.md`
- `architecture/services/events.md` (event contracts)
- `architecture/api-conventions.md`
- `services/catalog-service/README.md` (patterns to follow)
- `architecture/use-cases/phase-4-decisions.md` (binding; wins over older documents)

## Scope
- Consumers of `FulfillmentOrderReadyForPicking/Picked/Packed/Cancelled` (PICKING, PACKING; standard and return-to-seller) and `QuarantineDispositionDecided` (`DISPOSE` only) / `QuarantineLotDisposed` (DISPOSAL).
- Task source context (number, seller, short line summary) from the events; staff cancellation codes per TL-36 carried as context only.

## Out of scope
- Task API ([[EPIC-004]]/12 (#128)).

## Decisions for this issue
Open points of the use cases decided here (phase-4 decision TL-28); do not decide differently without asking the orchestrator.

- UC-WAREHOUSE-024: no cancel path for `DISPOSAL` tasks in v1 (decisions are final).

## Acceptance criteria
- [ ] All acceptance criteria of the linked use cases are covered by automated tests (unit + Testcontainers integration); test names or comments cite the UC and criterion.
- [ ] Each event creates/completes/cancels exactly the task the UC names; duplicates are no-ops.
- [ ] `QuarantineDispositionDecided` with `RETURN_TO_SELLER` creates no task.
- [ ] Unknown enum values or impossible states -> DLT without retry (TL-9).
- [ ] Errors are problem details with the codes of the use cases (api-conventions, phase-4 TL-1/TL-5); missing token -> `401`, wrong role -> `403`; warehouse scope and seller tenancy follow ADR-0017 (out of scope -> `404`/empty page).
- [ ] `./mvnw verify` passes (line coverage >= 75 %); `openapi.json` regenerated and committed (drift test green); CI green.
- [ ] Published events and audit entries go through the outbox in the business transaction and match `architecture/services/events.md` and the service's audit list; consumers deduplicate via the inbox and follow TL-9.

## Dependencies
- [[EPIC-004]]/10 (#122) — feat(warehouse): task queue, auto-assignment and inbound tasks

## Definition of done
- One PR for this issue only, description contains `Closes #<this issue>`; branch `feature/<issue-no>-tasks-fulfillment-disposal` (or `chore/...`).
- If a product decision is unclear or tests fail, comment on this issue instead of opening a PR.
