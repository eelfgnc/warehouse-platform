GitHub issue: #54

# feat(catalog): lock tracking mode on InboundShipmentSubmitted

> Epic: [[EPIC-002]] · Proposed sprint: 2 · Phase: MVP · Parallel group: F · Area: `backend:catalog-service`

## Goal
Lock the tracking mode of every product of a submitted inbound shipment; inbound's snapshot is authoritative.

## Related documents
- `architecture/use-cases/catalog/UC-CATALOG-005.md` (UC-CATALOG-005: Lock the tracking mode when an inbound shipment is submitted)
- `architecture/services/catalog-service.md`
- `architecture/database/catalog-service.md`
- `architecture/services/events.md` (event contracts)
- `architecture/api-conventions.md`
- `services/catalog-service/README.md` (patterns to follow)
- `architecture/use-cases/phase-4-decisions.md` (binding; wins over older documents)

## Scope
- Kafka consumer of `inbound.inbound-shipment.events` (`InboundShipmentSubmitted` only) using the inbox pattern.
- Set the lock; if the current mode differs from the line's `trackingMode`, restore the submitted mode and audit `TRACKING_MODE_RESTORED` with actor `system:catalog-service`; publish `ProductUpdated` only if something changed.
- TL-9 error handling (unknown product = impossible state -> DLT, no retry).

## Out of scope
- Any inbound-service code (contract from `events.md`).

## Acceptance criteria
- [ ] All acceptance criteria of the linked use cases are covered by automated tests (unit + Testcontainers integration); test names or comments cite the UC and criterion.
- [ ] Already locked product with the same mode -> no write, no event (duplicate and replayed events are no-ops).
- [ ] Mode mismatch -> mode restored, `TRACKING_MODE_RESTORED` audited, `ProductUpdated` published once.
- [ ] Unparseable payload -> dead-letter topic without retry, logged at ERROR (TL-9).
- [ ] Errors are problem details with the codes of the use cases (api-conventions, phase-4 TL-1/TL-5); missing token -> `401`, wrong role -> `403`; warehouse scope and seller tenancy follow ADR-0017 (out of scope -> `404`/empty page).
- [ ] `./mvnw verify` passes (line coverage >= 75 %); `openapi.json` regenerated and committed (drift test green); CI green.
- [ ] Published events and audit entries go through the outbox in the business transaction and match `architecture/services/events.md` and the service's audit list; consumers deduplicate via the inbox and follow TL-9.

## Dependencies
- [[EPIC-002]]/02 (#49) — feat(catalog): update, deactivate and reactivate products
- Contract only (not blocking; stub it in tests): [[EPIC-005]]/04 (#73) — feat(inbound): submit and seller-cancel inbound shipments

## Definition of done
- One PR for this issue only, description contains `Closes #<this issue>`; branch `feature/<issue-no>-tracking-mode-lock` (or `chore/...`).
- If a product decision is unclear or tests fail, comment on this issue instead of opening a PR.
