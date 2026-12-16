GitHub issue: #129

# feat(attachment): internal attachment validation

> Epic: [[EPIC-008]] · Proposed sprint: 7 · Phase: v1 · Parallel group: AQ · Area: `backend:attachment-service`

## Goal
Validate attachment references for inbound, fulfillment and inventory.

## Related documents
- `architecture/use-cases/attachment/UC-ATTACHMENT-004.md` (UC-ATTACHMENT-004: Validate attachment references for another service)
- `architecture/services/attachment-service.md`
- `architecture/database/attachment-service.md`
- `architecture/adr/0011-file-and-attachment-storage.md`
- `architecture/services/events.md` (event contracts)
- `architecture/api-conventions.md`
- `services/catalog-service/README.md` (patterns to follow)
- `architecture/use-cases/phase-4-decisions.md` (binding; wins over older documents)

## Scope
- `POST /internal/v1/attachment-validations` (forwarded **staff** token only; `SERVICE`/`SELLER` -> `403`, TL-25): `sellerId`, IDs (max 100, TL-12); records `lastValidatedAt`.

## Out of scope
- None.

## Acceptance criteria
- [ ] All acceptance criteria of the linked use cases are covered by automated tests (unit + Testcontainers integration); test names or comments cite the UC and criterion.
- [ ] Returns per ID whether it exists, belongs to the seller and is not deleted.
- [ ] > 100 IDs -> `422 VALIDATION_FAILED`.
- [ ] Errors are problem details with the codes of the use cases (api-conventions, phase-4 TL-1/TL-5); missing token -> `401`, wrong role -> `403`; warehouse scope and seller tenancy follow ADR-0017 (out of scope -> `404`/empty page).
- [ ] `./mvnw verify` passes (line coverage >= 75 %); `openapi.json` regenerated and committed (drift test green); CI green.

## Dependencies
- [[EPIC-008]]/02 (#123) — feat(attachment): upload attachments

## Definition of done
- One PR for this issue only, description contains `Closes #<this issue>`; branch `feature/<issue-no>-validation-endpoint` (or `chore/...`).
- If a product decision is unclear or tests fail, comment on this issue instead of opening a PR.
