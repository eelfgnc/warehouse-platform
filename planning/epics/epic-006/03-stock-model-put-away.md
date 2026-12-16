GitHub issue: #80

# feat(inventory): stock items, inventory units and stock on put away

> Epic: [[EPIC-006]] · Proposed sprint: 4 · Phase: MVP · Parallel group: R · Area: `backend:inventory-service`

## Goal
Create the stock model and add stock (and AVAILABLE units) when inbound records a put away.

## Related documents
- `architecture/use-cases/inventory/UC-INVENTORY-013.md` (UC-INVENTORY-013: Add stock on put away)
- `architecture/services/inventory-service.md`
- `architecture/database/inventory-service.md`
- `architecture/services/events.md` (event contracts)
- `architecture/api-conventions.md`
- `services/catalog-service/README.md` (patterns to follow)
- `architecture/use-cases/phase-4-decisions.md` (binding; wins over older documents)

## Scope
- Migrations for `stock_item`, `inventory_unit` (+ history) as in the DB document.
- Consumer of `InboundPutAwayRecorded`: increase `onHand`/`available` at the location; SERIALIZED: create units `AVAILABLE` with barcode and manufacturer serial.

## Out of scope
- Low-stock check (added by [[EPIC-006]]/12 (#136)).

## Acceptance criteria
- [ ] All acceptance criteria of the linked use cases are covered by automated tests (unit + Testcontainers integration); test names or comments cite the UC and criterion.
- [ ] Duplicate delivery changes nothing; QUANTITY and SERIALIZED stock stay consistent (`onHand` = units at location).
- [ ] Unknown location/product in the read model -> retried, then DLT (TL-9).
- [ ] Errors are problem details with the codes of the use cases (api-conventions, phase-4 TL-1/TL-5); missing token -> `401`, wrong role -> `403`; warehouse scope and seller tenancy follow ADR-0017 (out of scope -> `404`/empty page).
- [ ] `./mvnw verify` passes (line coverage >= 75 %); `openapi.json` regenerated and committed (drift test green); CI green.
- [ ] Published events and audit entries go through the outbox in the business transaction and match `architecture/services/events.md` and the service's audit list; consumers deduplicate via the inbox and follow TL-9.

## Dependencies
- [[EPIC-006]]/02 (#76) — feat(inventory): product, warehouse and location read models with backfill

## Definition of done
- One PR for this issue only, description contains `Closes #<this issue>`; branch `feature/<issue-no>-stock-model-put-away` (or `chore/...`).
- If a product decision is unclear or tests fail, comment on this issue instead of opening a PR.
