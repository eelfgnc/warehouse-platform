GitHub issue: #85

# feat(inbound): record inspection with unit barcodes and photos

> Epic: [[EPIC-005]] · Proposed sprint: 4 · Phase: MVP · Parallel group: T · Area: `backend:inbound-service`

## Goal
Staff record accepted/rejected quantities per line with reasons, photos and quarantine location; SERIALIZED units get warehouse barcodes.

## Related documents
- `architecture/use-cases/inbound/UC-INBOUND-009.md` (UC-INBOUND-009: Record inspection of an inbound shipment)
- `architecture/services/inbound-service.md`
- `architecture/database/inbound-service.md`
- `architecture/services/events.md` (event contracts)
- `architecture/api-conventions.md`
- `services/catalog-service/README.md` (patterns to follow)
- `architecture/use-cases/phase-4-decisions.md` (binding; wins over older documents)

## Scope
- `POST /api/v1/ops/inbound-shipments/{id}/inspect` (**Idempotency-Key required**; only from `RECEIVED`).
- SERIALIZED lines: optional ordered `units[]` (TL-31); barcodes `IU...` generated for accepted and rejected units and returned in request order.
- Attachment validation via `POST /internal/v1/attachment-validations` (forwarded staff token, TL-25) only when attachment IDs are present; tests stub the contract of UC-ATTACHMENT-004.
- `InboundShipmentInspected` (and `InboundShipmentCompleted` when nothing was accepted); audit `INSPECTION_COMPLETED`.

## Out of scope
- attachment-service itself ([[EPIC-008]]/04 (#129)).

## Decisions for this issue
Open points of the use cases decided here (phase-4 decision TL-28); do not decide differently without asking the orchestrator.

- UC-INBOUND-009 OD-4: photos are attached **per line** only (no per-unit photos in v1).

## Acceptance criteria
- [ ] All acceptance criteria of the linked use cases are covered by automated tests (unit + Testcontainers integration); test names or comments cite the UC and criterion.
- [ ] accepted + rejected != received -> `422 INSPECTION_QUANTITY_MISMATCH`; `OTHER` without note -> `422 REJECTION_NOTE_REQUIRED`; > 10 photos per line -> `422 VALIDATION_FAILED`.
- [ ] Invalid/foreign attachment -> `422 INVALID_ATTACHMENT`; attachment-service unreachable -> `503`.
- [ ] Rejected items require an active `QUARANTINE` location of the shipment's warehouse, else `422 INVALID_LOCATION`.
- [ ] Barcodes are unique and returned in the order of `units[]`.
- [ ] Errors are problem details with the codes of the use cases (api-conventions, phase-4 TL-1/TL-5); missing token -> `401`, wrong role -> `403`; warehouse scope and seller tenancy follow ADR-0017 (out of scope -> `404`/empty page).
- [ ] `./mvnw verify` passes (line coverage >= 75 %); `openapi.json` regenerated and committed (drift test green); CI green.
- [ ] Published events and audit entries go through the outbox in the business transaction and match `architecture/services/events.md` and the service's audit list; consumers deduplicate via the inbox and follow TL-9.

## Dependencies
- [[EPIC-005]]/06 (#82) — feat(inbound): record receipt of an inbound shipment
- Contract only (not blocking; stub it in tests): [[EPIC-008]]/04 (#129) — feat(attachment): internal attachment validation

## Definition of done
- One PR for this issue only, description contains `Closes #<this issue>`; branch `feature/<issue-no>-inspect` (or `chore/...`).
- If a product decision is unclear or tests fail, comment on this issue instead of opening a PR.
