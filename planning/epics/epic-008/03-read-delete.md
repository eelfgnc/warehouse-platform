GitHub issue: #126

# feat(attachment): metadata, download and delete

> Epic: [[EPIC-008]] · Proposed sprint: 7 · Phase: v1 · Parallel group: AP · Area: `backend:attachment-service`

## Goal
Serve attachment metadata and content with tenancy rules; delete unlinked attachments.

## Related documents
- `architecture/use-cases/attachment/UC-ATTACHMENT-002.md` (UC-ATTACHMENT-002: View attachment metadata and download its content)
- `architecture/use-cases/attachment/UC-ATTACHMENT-003.md` (UC-ATTACHMENT-003: Delete an unlinked attachment)
- `architecture/services/attachment-service.md`
- `architecture/database/attachment-service.md`
- `architecture/adr/0011-file-and-attachment-storage.md`
- `architecture/services/events.md` (event contracts)
- `architecture/api-conventions.md`
- `services/catalog-service/README.md` (patterns to follow)
- `architecture/use-cases/phase-4-decisions.md` (binding; wins over older documents)

## Scope
- `GET /api/v1/attachments/{id}`, `GET .../content` (`Content-Disposition: inline`), `DELETE /api/v1/attachments/{id}` (uploader, Admin); audits per TL-37.

## Out of scope
- None.

## Decisions for this issue
Open points of the use cases decided here (phase-4 decision TL-28); do not decide differently without asking the orchestrator.

- UC-ATTACHMENT-003: a staff member who may read the attachment but is not its uploader gets `403 ACCESS_DENIED` on delete (as the UC states).

## Acceptance criteria
- [ ] All acceptance criteria of the linked use cases are covered by automated tests (unit + Testcontainers integration); test names or comments cite the UC and criterion.
- [ ] Seller reads own uploads; staff uploads of their seller only once `LINKED`; otherwise `404` (TL-30, PO-2).
- [ ] Seller sees uploader role only, never the staff user ID.
- [ ] Deleting a linked attachment -> `409 ATTACHMENT_LINKED`.
- [ ] Errors are problem details with the codes of the use cases (api-conventions, phase-4 TL-1/TL-5); missing token -> `401`, wrong role -> `403`; warehouse scope and seller tenancy follow ADR-0017 (out of scope -> `404`/empty page).
- [ ] `./mvnw verify` passes (line coverage >= 75 %); `openapi.json` regenerated and committed (drift test green); CI green.
- [ ] Published events and audit entries go through the outbox in the business transaction and match `architecture/services/events.md` and the service's audit list; consumers deduplicate via the inbox and follow TL-9.

## Dependencies
- [[EPIC-008]]/02 (#123) — feat(attachment): upload attachments

## Definition of done
- One PR for this issue only, description contains `Closes #<this issue>`; branch `feature/<issue-no>-read-delete` (or `chore/...`).
- If a product decision is unclear or tests fail, comment on this issue instead of opening a PR.
