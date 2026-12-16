GitHub issue: #96

# feat(fulfillment): create standard orders and seller order views

> Epic: [[EPIC-007]] · Proposed sprint: 5 · Phase: MVP · Parallel group: Y · Area: `backend:fulfillment-service`

## Goal
Sellers create standard fulfillment orders after an immediate availability pre-check and view their orders.

## Related documents
- `architecture/use-cases/fulfillment/UC-FULFILLMENT-001.md` (UC-FULFILLMENT-001: Create a standard fulfillment order)
- `architecture/use-cases/fulfillment/UC-FULFILLMENT-002.md` (UC-FULFILLMENT-002: View own fulfillment orders (seller view))
- `architecture/services/fulfillment-service.md`
- `architecture/database/fulfillment-service.md`
- `architecture/services/events.md` (event contracts)
- `architecture/api-conventions.md`
- `services/catalog-service/README.md` (patterns to follow)
- `architecture/use-cases/phase-4-decisions.md` (binding; wins over older documents)

## Scope
- Migrations (DB document); `FO-` numbers.
- `POST /api/v1/fulfillment-orders` (**Idempotency-Key required**): validate lines against the read model, call `POST /internal/v1/availability-checks` with the forwarded seller token (tests stub UC-INVENTORY-011), store `AWAITING_RESERVATION`, publish `FulfillmentOrderCreated`; audit.
- `GET /api/v1/fulfillment-orders` (filters `status`, `type`, `q`, `createdFrom/To`; Admin `sellerId`) and detail (incl. `packingAttachmentIds`, PO-2).

## Out of scope
- Reservation results, cancel, retry.

## Decisions for this issue
Open points of the use cases decided here (phase-4 decision TL-28); do not decide differently without asking the orchestrator.

- UC-FULFILLMENT-002: the list summary uses the field set proposed in the UC (no recipient phone, e-mail or address in the list).

## Acceptance criteria
- [ ] All acceptance criteria of the linked use cases are covered by automated tests (unit + Testcontainers integration); test names or comments cite the UC and criterion.
- [ ] Not fulfillable -> `422 INSUFFICIENT_STOCK` with product-level `shortages[]` only (TL-32).
- [ ] Recipient name, address, phone **and** e-mail required; sales channel <= 100; limits TL-12.
- [ ] Inventory unreachable -> `503`, nothing stored.
- [ ] No warehouse data in seller schemas.
- [ ] Errors are problem details with the codes of the use cases (api-conventions, phase-4 TL-1/TL-5); missing token -> `401`, wrong role -> `403`; warehouse scope and seller tenancy follow ADR-0017 (out of scope -> `404`/empty page).
- [ ] `./mvnw verify` passes (line coverage >= 75 %); `openapi.json` regenerated and committed (drift test green); CI green.
- [ ] Published events and audit entries go through the outbox in the business transaction and match `architecture/services/events.md` and the service's audit list; consumers deduplicate via the inbox and follow TL-9.

## Dependencies
- [[EPIC-007]]/02 (#93) — feat(fulfillment): product read model with backfill
- Contract only (not blocking; stub it in tests): [[EPIC-006]]/08 (#101) — feat(inventory): internal availability pre-check

## Definition of done
- One PR for this issue only, description contains `Closes #<this issue>`; branch `feature/<issue-no>-create-order-seller-view` (or `chore/...`).
- If a product decision is unclear or tests fail, comment on this issue instead of opening a PR.
