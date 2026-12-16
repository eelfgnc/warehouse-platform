GitHub issue: #82

# feat(inbound): record receipt of an inbound shipment

> Epic: [[EPIC-005]] · Proposed sprint: 4 · Phase: MVP · Parallel group: S · Area: `backend:inbound-service`

## Goal
Staff record real counts per line, packages arrived and package flags; differences are kept for the seller.

## Related documents
- `architecture/use-cases/inbound/UC-INBOUND-008.md` (UC-INBOUND-008: Record receipt of an inbound shipment)
- `architecture/services/inbound-service.md`
- `architecture/database/inbound-service.md`
- `architecture/services/events.md` (event contracts)
- `architecture/api-conventions.md`
- `services/catalog-service/README.md` (patterns to follow)
- `architecture/use-cases/phase-4-decisions.md` (binding; wins over older documents)

## Scope
- `POST /api/v1/ops/inbound-shipments/{id}/receive` (Worker, Manager; **Idempotency-Key required**; only from `SUBMITTED`); `InboundShipmentReceived` with differences; audit `INBOUND_RECEIPT_RECORDED`.

## Out of scope
- Inspection.

## Decisions for this issue
Open points of the use cases decided here (phase-4 decision TL-28); do not decide differently without asking the orchestrator.

- UC-INBOUND-008 OD-1: `packagesReceivedCount` is informational; no cross-check with `NOT_ARRIVED` flags.
- UC-INBOUND-008 OD-2: a receipt with every line `receivedQuantity = 0` is accepted; the shipment goes to `RECEIVED` and inspection completes it with nothing accepted. No automatic cancellation.

## Acceptance criteria
- [ ] All acceptance criteria of the linked use cases are covered by automated tests (unit + Testcontainers integration); test names or comments cite the UC and criterion.
- [ ] Wrong state -> `409 INVALID_STATE_TRANSITION`; per-line differences stored and shown in both views.
- [ ] Replay with the same key returns the stored response; a different body -> `422 IDEMPOTENCY_KEY_REUSED`.
- [ ] Errors are problem details with the codes of the use cases (api-conventions, phase-4 TL-1/TL-5); missing token -> `401`, wrong role -> `403`; warehouse scope and seller tenancy follow ADR-0017 (out of scope -> `404`/empty page).
- [ ] `./mvnw verify` passes (line coverage >= 75 %); `openapi.json` regenerated and committed (drift test green); CI green.
- [ ] Published events and audit entries go through the outbox in the business transaction and match `architecture/services/events.md` and the service's audit list; consumers deduplicate via the inbox and follow TL-9.

## Dependencies
- [[EPIC-005]]/05 (#79) — feat(inbound): staff view of inbound shipments and staff cancellation

## Definition of done
- One PR for this issue only, description contains `Closes #<this issue>`; branch `feature/<issue-no>-receive` (or `chore/...`).
- If a product decision is unclear or tests fail, comment on this issue instead of opening a PR.
