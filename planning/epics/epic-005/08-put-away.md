GitHub issue: #87

# feat(inbound): record put away of accepted items

> Epic: [[EPIC-005]] · Proposed sprint: 4 · Phase: MVP · Parallel group: U · Area: `backend:inbound-service`

## Goal
Staff place accepted items into storage locations, possibly in parts; the shipment completes when all are placed.

## Related documents
- `architecture/use-cases/inbound/UC-INBOUND-010.md` (UC-INBOUND-010: Record put away of accepted items)
- `architecture/services/inbound-service.md`
- `architecture/database/inbound-service.md`
- `architecture/services/events.md` (event contracts)
- `architecture/api-conventions.md`
- `services/catalog-service/README.md` (patterns to follow)
- `architecture/use-cases/phase-4-decisions.md` (binding; wins over older documents)

## Scope
- `POST /api/v1/ops/inbound-shipments/{id}/put-aways` (**Idempotency-Key required**; only from `INSPECTED`; row lock instead of `version`, optional `version` TL-6).
- `InboundPutAwayRecorded` per call; `InboundShipmentCompleted` when everything is placed; audit `PUT_AWAY_RECORDED`.

## Out of scope
- Stock increase (inventory, [[EPIC-006]]/03 (#80)).

## Decisions for this issue
Open points of the use cases decided here (phase-4 decision TL-28); do not decide differently without asking the orchestrator.

- UC-INBOUND-010 OD-2: for a SERIALIZED item, `quantity` may be sent together with `unitBarcodes` only if it equals the number of barcodes; otherwise `422 VALIDATION_FAILED`.

## Acceptance criteria
- [ ] All acceptance criteria of the linked use cases are covered by automated tests (unit + Testcontainers integration); test names or comments cite the UC and criterion.
- [ ] More than accepted -> `422 PUT_AWAY_EXCEEDS_ACCEPTED`; target not an active `STORAGE` location of the warehouse -> `422 INVALID_LOCATION`; unknown barcode -> `422 UNKNOWN_UNIT_BARCODE` (exact match after trimming, TL-14).
- [ ] Duplicate line + location in one request -> `422` (TL-20).
- [ ] Two concurrent partial put aways never exceed the accepted quantity (concurrency test).
- [ ] Errors are problem details with the codes of the use cases (api-conventions, phase-4 TL-1/TL-5); missing token -> `401`, wrong role -> `403`; warehouse scope and seller tenancy follow ADR-0017 (out of scope -> `404`/empty page).
- [ ] `./mvnw verify` passes (line coverage >= 75 %); `openapi.json` regenerated and committed (drift test green); CI green.
- [ ] Published events and audit entries go through the outbox in the business transaction and match `architecture/services/events.md` and the service's audit list; consumers deduplicate via the inbox and follow TL-9.

## Dependencies
- [[EPIC-005]]/07 (#85) — feat(inbound): record inspection with unit barcodes and photos

## Definition of done
- One PR for this issue only, description contains `Closes #<this issue>`; branch `feature/<issue-no>-put-away` (or `chore/...`).
- If a product decision is unclear or tests fail, comment on this issue instead of opening a PR.
