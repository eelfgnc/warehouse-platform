GitHub issue: #153

# feat(inventory): move stock between locations

> Epic: [[EPIC-006]] · Proposed sprint: 9 · Phase: v1 · Parallel group: BC · Area: `backend:inventory-service`

## Goal
Staff move unreserved stock between locations of one warehouse (e.g. to empty a location).

## Related documents
- `architecture/use-cases/inventory/UC-INVENTORY-021.md` (UC-INVENTORY-021: Move stock between locations)
- `architecture/services/inventory-service.md`
- `architecture/database/inventory-service.md`
- `architecture/services/events.md` (event contracts)
- `architecture/api-conventions.md`
- `services/catalog-service/README.md` (patterns to follow)
- `architecture/use-cases/phase-4-decisions.md` (binding; wins over older documents)

## Scope
- Migration `stock_move`; `POST /api/v1/stock-moves` (**Idempotency-Key required**), `GET` list + detail; audit `STOCK_MOVED` (staff-only); no business event (TL-34).

## Out of scope
- Moves between warehouses, of reserved stock or of lots.

## Acceptance criteria
- [ ] All acceptance criteria of the linked use cases are covered by automated tests (unit + Testcontainers integration); test names or comments cite the UC and criterion.
- [ ] Only `available` / `AVAILABLE` stock moves (`422 RESERVED_STOCK_PROTECTED`; beyond `onHand` `422 NEGATIVE_STOCK_NOT_ALLOWED`).
- [ ] Target must be an active `STORAGE` location of the same warehouse; source may be inactive.
- [ ] Totals unchanged; seller views unaffected.
- [ ] Errors are problem details with the codes of the use cases (api-conventions, phase-4 TL-1/TL-5); missing token -> `401`, wrong role -> `403`; warehouse scope and seller tenancy follow ADR-0017 (out of scope -> `404`/empty page).
- [ ] `./mvnw verify` passes (line coverage >= 75 %); `openapi.json` regenerated and committed (drift test green); CI green.
- [ ] Published events and audit entries go through the outbox in the business transaction and match `architecture/services/events.md` and the service's audit list; consumers deduplicate via the inbox and follow TL-9.

## Dependencies
- [[EPIC-006]]/16 (#148) — feat(inventory): stock adjustments (count correction, lost, found) and correction history

## Definition of done
- One PR for this issue only, description contains `Closes #<this issue>`; branch `feature/<issue-no>-stock-moves` (or `chore/...`).
- If a product decision is unclear or tests fail, comment on this issue instead of opening a PR.
