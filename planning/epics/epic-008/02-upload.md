GitHub issue: #123

# feat(attachment): upload attachments

> Epic: [[EPIC-008]] · Proposed sprint: 7 · Phase: v1 · Parallel group: AO · Area: `backend:attachment-service`

## Goal
Sellers and staff upload photos and PDFs stored in object storage.

## Related documents
- `architecture/use-cases/attachment/UC-ATTACHMENT-001.md` (UC-ATTACHMENT-001: Upload an attachment)
- `architecture/services/attachment-service.md`
- `architecture/database/attachment-service.md`
- `architecture/adr/0011-file-and-attachment-storage.md`
- `architecture/services/events.md` (event contracts)
- `architecture/api-conventions.md`
- `services/catalog-service/README.md` (patterns to follow)
- `architecture/use-cases/phase-4-decisions.md` (binding; wins over older documents)

## Scope
- Migration `attachment`; `POST /api/v1/attachments` multipart (`file`, `sellerId` for staff; TL-14), JPEG/PNG/WebP/PDF, max 10 MiB; checksum, size; key `<sellerId>/<attachmentId>`.
- Audits `ATTACHMENT_UPLOADED` (seller uploads) or `STAFF_ATTACHMENT_UPLOADED` (staff/Admin, TL-37).

## Out of scope
- None.

## Acceptance criteria
- [ ] All acceptance criteria of the linked use cases are covered by automated tests (unit + Testcontainers integration); test names or comments cite the UC and criterion.
- [ ] Too large -> `413 FILE_TOO_LARGE`; wrong type (sniffed, not only the header) -> `415 UNSUPPORTED_MEDIA_TYPE`.
- [ ] Staff without `sellerId` -> `422 SELLER_ID_REQUIRED`; file name > 255 after sanitising -> `422`.
- [ ] Bytes and metadata consistent if the S3 put fails (no orphan row).
- [ ] Errors are problem details with the codes of the use cases (api-conventions, phase-4 TL-1/TL-5); missing token -> `401`, wrong role -> `403`; warehouse scope and seller tenancy follow ADR-0017 (out of scope -> `404`/empty page).
- [ ] `./mvnw verify` passes (line coverage >= 75 %); `openapi.json` regenerated and committed (drift test green); CI green.
- [ ] Published events and audit entries go through the outbox in the business transaction and match `architecture/services/events.md` and the service's audit list; consumers deduplicate via the inbox and follow TL-9.

## Dependencies
- [[EPIC-008]]/01 (#108) — feat(attachment): attachment-service technical skeleton and compose profile

## Definition of done
- One PR for this issue only, description contains `Closes #<this issue>`; branch `feature/<issue-no>-upload` (or `chore/...`).
- If a product decision is unclear or tests fail, comment on this issue instead of opening a PR.
