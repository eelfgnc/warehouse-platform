GitHub issue: #112

# feat(fulfillment): record packing with photos

> Epic: [[EPIC-007]] · Proposed sprint: 6 · Phase: MVP · Parallel group: AG · Area: `backend:fulfillment-service`

## Goal
Staff record parcel weight, dimensions and up to 10 photos.

## Related documents
- `architecture/use-cases/fulfillment/UC-FULFILLMENT-011.md` (UC-FULFILLMENT-011: Record packing of an order)
- `architecture/services/fulfillment-service.md`
- `architecture/database/fulfillment-service.md`
- `architecture/services/events.md` (event contracts)
- `architecture/api-conventions.md`
- `services/catalog-service/README.md` (patterns to follow)
- `architecture/use-cases/phase-4-decisions.md` (binding; wins over older documents)

## Scope
- `POST /api/v1/ops/fulfillment-orders/{id}/pack` (from `PICKED`); attachment validation with the forwarded token when IDs are present (tests stub UC-ATTACHMENT-004); `FulfillmentOrderPacked`; audit.

## Out of scope
- None.

## Acceptance criteria
- [ ] All acceptance criteria of the linked use cases are covered by automated tests (unit + Testcontainers integration); test names or comments cite the UC and criterion.
- [ ] > 10 photos -> `422 TOO_MANY_ATTACHMENTS`/`VALIDATION_FAILED` as the UC states; invalid -> `422 INVALID_ATTACHMENT`.
- [ ] Weight <= 1 000 kg, dimensions <= 300 cm (TL-12).
- [ ] Errors are problem details with the codes of the use cases (api-conventions, phase-4 TL-1/TL-5); missing token -> `401`, wrong role -> `403`; warehouse scope and seller tenancy follow ADR-0017 (out of scope -> `404`/empty page).
- [ ] `./mvnw verify` passes (line coverage >= 75 %); `openapi.json` regenerated and committed (drift test green); CI green.
- [ ] Published events and audit entries go through the outbox in the business transaction and match `architecture/services/events.md` and the service's audit list; consumers deduplicate via the inbox and follow TL-9.

## Dependencies
- [[EPIC-007]]/07 (#110) — feat(fulfillment): confirm picking
- Contract only (not blocking; stub it in tests): [[EPIC-008]]/04 (#129) — feat(attachment): internal attachment validation

## Definition of done
- One PR for this issue only, description contains `Closes #<this issue>`; branch `feature/<issue-no>-pack` (or `chore/...`).
- If a product decision is unclear or tests fail, comment on this issue instead of opening a PR.
