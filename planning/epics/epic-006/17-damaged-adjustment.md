GitHub issue: #151

# feat(inventory): DAMAGED adjustment into quarantine

> Epic: [[EPIC-006]] · Proposed sprint: 9 · Phase: v1 · Parallel group: BB · Area: `backend:inventory-service`

## Goal
Managers move damaged stock into a new quarantine lot (with photos) for the seller to decide.

## Related documents
- `architecture/use-cases/inventory/UC-INVENTORY-009.md` (UC-INVENTORY-009: Record damaged stock (DAMAGED adjustment to quarantine))
- `architecture/services/inventory-service.md`
- `architecture/database/inventory-service.md`
- `architecture/services/events.md` (event contracts)
- `architecture/api-conventions.md`
- `services/catalog-service/README.md` (patterns to follow)
- `architecture/use-cases/phase-4-decisions.md` (binding; wins over older documents)

## Scope
- `DAMAGED` in `POST /api/v1/stock-adjustments`: `damageReasonCode`, optional `attachmentIds` (<= 10, validated with attachment-service, forwarded token), required `quarantineLocationId` (TL-35); new lot source `ADJUSTMENT` with reason note = `sellerNote` (TL-21); `QuarantineLotCreated`, `StockAdjusted`.

## Out of scope
- Attachment linking (attachment-service).

## Decisions for this issue
Open points of the use cases decided here (phase-4 decision TL-28); do not decide differently without asking the orchestrator.

- UC-INVENTORY-009 OD-3: the source of a `DAMAGED` adjustment must be an active `STORAGE` location; any other type -> `422 INVALID_LOCATION`.

## Acceptance criteria
- [ ] All acceptance criteria of the linked use cases are covered by automated tests (unit + Testcontainers integration); test names or comments cite the UC and criterion.
- [ ] Missing/invalid quarantine location -> `422 QUARANTINE_LOCATION_REQUIRED`; missing damage reason -> `422 DAMAGE_REASON_REQUIRED`; `OTHER` without `sellerNote` -> `422 REJECTION_NOTE_REQUIRED`.
- [ ] Invalid attachment -> `422 INVALID_ATTACHMENT`; attachment-service down -> `503`.
- [ ] Errors are problem details with the codes of the use cases (api-conventions, phase-4 TL-1/TL-5); missing token -> `401`, wrong role -> `403`; warehouse scope and seller tenancy follow ADR-0017 (out of scope -> `404`/empty page).
- [ ] `./mvnw verify` passes (line coverage >= 75 %); `openapi.json` regenerated and committed (drift test green); CI green.
- [ ] Published events and audit entries go through the outbox in the business transaction and match `architecture/services/events.md` and the service's audit list; consumers deduplicate via the inbox and follow TL-9.

## Dependencies
- [[EPIC-006]]/16 (#148) — feat(inventory): stock adjustments (count correction, lost, found) and correction history
- Contract only (not blocking; stub it in tests): [[EPIC-008]]/04 (#129) — feat(attachment): internal attachment validation

## Definition of done
- One PR for this issue only, description contains `Closes #<this issue>`; branch `feature/<issue-no>-damaged-adjustment` (or `chore/...`).
- If a product decision is unclear or tests fail, comment on this issue instead of opening a PR.
