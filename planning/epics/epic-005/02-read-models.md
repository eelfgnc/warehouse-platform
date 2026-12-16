GitHub issue: #67

# feat(inbound): product, warehouse and location read models with backfill

> Epic: [[EPIC-005]] · Proposed sprint: 3 · Phase: MVP · Parallel group: L · Area: `backend:inbound-service`

## Goal
Keep the product, warehouse and location read models inbound needs, including backfill.

## Related documents
- `architecture/use-cases/inbound/UC-INBOUND-011.md` (UC-INBOUND-011: Maintain product, warehouse and location read models (inbound))
- `architecture/services/inbound-service.md`
- `architecture/database/inbound-service.md`
- `architecture/services/events.md` (event contracts)
- `architecture/api-conventions.md`
- `services/catalog-service/README.md` (patterns to follow)
- `architecture/use-cases/phase-4-decisions.md` (binding; wins over older documents)

## Scope
- Migrations for the read-model tables (DB document).
- Consumers of `catalog.product.events`, `warehouse.warehouse.events`, `warehouse.location.events` (last-writer-wins by event time/version as the UC states).
- Backfill client for `/internal/v1/products`, `/internal/v1/warehouses`, `/internal/v1/locations` using the `inbound-service` client credentials (role `SERVICE`); tests stub the endpoints.

## Out of scope
- Owner endpoints ([[EPIC-002]]/04 (#57), [[EPIC-004]]/05 (#69)).

## Decisions for this issue
Open points of the use cases decided here (phase-4 decision TL-28); do not decide differently without asking the orchestrator.

- Backfill trigger (open in UC-INBOUND-011 OD-1 / UC-INVENTORY-019 OD-1): on application start, each read-model table that is **empty** is filled from the owner's `/internal/v1/...` endpoint (paginated, client-credentials token with role `SERVICE`). A manual re-run is done by setting `READ_MODEL_BACKFILL=force` and restarting; no new HTTP endpoint is added. Documented in the service README.

## Acceptance criteria
- [ ] All acceptance criteria of the linked use cases are covered by automated tests (unit + Testcontainers integration); test names or comments cite the UC and criterion.
- [ ] Out-of-order and duplicate events leave the newest state (tests).
- [ ] Empty tables are filled on start-up from stubbed endpoints; non-empty tables are not touched unless forced.
- [ ] A missing read-model row during a business call is handled as the UC states (TL-9: retryable in consumers).
- [ ] Errors are problem details with the codes of the use cases (api-conventions, phase-4 TL-1/TL-5); missing token -> `401`, wrong role -> `403`; warehouse scope and seller tenancy follow ADR-0017 (out of scope -> `404`/empty page).
- [ ] `./mvnw verify` passes (line coverage >= 75 %); `openapi.json` regenerated and committed (drift test green); CI green.
- [ ] Published events and audit entries go through the outbox in the business transaction and match `architecture/services/events.md` and the service's audit list; consumers deduplicate via the inbox and follow TL-9.

## Dependencies
- [[EPIC-005]]/01 (#60) — feat(inbound): inbound-service technical skeleton and compose profile
- Contract only (not blocking; stub it in tests): [[EPIC-002]]/04 (#57) — feat(catalog): internal product snapshot endpoint for backfill
- Contract only (not blocking; stub it in tests): [[EPIC-004]]/05 (#69) — feat(warehouse): internal warehouse and location snapshots for backfill

## Definition of done
- One PR for this issue only, description contains `Closes #<this issue>`; branch `feature/<issue-no>-read-models` (or `chore/...`).
- If a product decision is unclear or tests fail, comment on this issue instead of opening a PR.
