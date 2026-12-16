GitHub issue: #139

# feat(attachment): link attachments from events and clean up orphans

> Epic: [[EPIC-008]] · Proposed sprint: 8 · Phase: v1 · Parallel group: AV · Area: `backend:attachment-service`

## Goal
Mark attachments linked from business events and delete unlinked uploads after their retention.

## Related documents
- `architecture/use-cases/attachment/UC-ATTACHMENT-005.md` (UC-ATTACHMENT-005: Link attachments referenced by business events)
- `architecture/use-cases/attachment/UC-ATTACHMENT-006.md` (UC-ATTACHMENT-006: Clean up orphaned and failed uploads)
- `architecture/services/attachment-service.md`
- `architecture/database/attachment-service.md`
- `architecture/adr/0011-file-and-attachment-storage.md`
- `architecture/services/events.md` (event contracts)
- `architecture/api-conventions.md`
- `services/catalog-service/README.md` (patterns to follow)
- `architecture/use-cases/phase-4-decisions.md` (binding; wins over older documents)

## Scope
- Consumers of `InboundShipmentInspected`, `FulfillmentOrderPacked`, `QuarantineLotCreated` (reference types).
- Daily cleanup: validated-but-unlinked after 7 days, never validated after 24 hours; deletes bytes and row; audit with `system:attachment-service`.

## Out of scope
- None.

## Acceptance criteria
- [ ] All acceptance criteria of the linked use cases are covered by automated tests (unit + Testcontainers integration); test names or comments cite the UC and criterion.
- [ ] Linking is idempotent and keeps the first reference.
- [ ] Cleanup never deletes linked attachments (fixed `Clock` tests).
- [ ] Errors are problem details with the codes of the use cases (api-conventions, phase-4 TL-1/TL-5); missing token -> `401`, wrong role -> `403`; warehouse scope and seller tenancy follow ADR-0017 (out of scope -> `404`/empty page).
- [ ] `./mvnw verify` passes (line coverage >= 75 %); `openapi.json` regenerated and committed (drift test green); CI green.
- [ ] Published events and audit entries go through the outbox in the business transaction and match `architecture/services/events.md` and the service's audit list; consumers deduplicate via the inbox and follow TL-9.

## Dependencies
- [[EPIC-008]]/03 (#126) — feat(attachment): metadata, download and delete

## Definition of done
- One PR for this issue only, description contains `Closes #<this issue>`; branch `feature/<issue-no>-link-cleanup` (or `chore/...`).
- If a product decision is unclear or tests fail, comment on this issue instead of opening a PR.
