GitHub issue: #121

# test(e2e): Playwright smoke test of the MVP journey

> Epic: [[EPIC-001]] · Proposed sprint: 6 · Phase: MVP · Parallel group: AN · Area: `frontend`

## Goal
Prove the MVP journey works across the Compose stack.

## Related documents
- `frontend/README.md`
- `architecture/use-cases/phase-4-decisions.md` (binding; wins over older documents)

## Scope
- Playwright in `frontend/e2e/` (ADR-0013 item 4) run against `docker compose --profile apps` + `npm run dev`: register applicant -> apply -> admin approves -> seller creates product -> inbound draft/submit -> worker receives, inspects, puts away -> seller creates order -> worker picks, packs, ships -> seller sees tracking.
- `npm run e2e` script and README section.

## Out of scope
- Running E2E in CI (needs the full stack in GitHub Actions; separate decision).

## Acceptance criteria
- [ ] The journey passes locally from a clean `down -v` stack.
- [ ] Built with Mantine 9, the shared `DataTable` wrapper and @mantine/form (ADR-0016); TanStack Query for server state; all UI text in English.
- [ ] Types come from the committed `openapi.json` of the service (`npm run generate:api` leaves the tree clean); component tests mock the API layer, so no running backend is needed.
- [ ] Problem-details errors are shown with friendly messages per error code; `errors[]` map to form fields; loading, empty and error states use the shared components.
- [ ] `npm run lint`, `npm run typecheck`, `npm test` (coverage >= 75 %) and `npm run build` pass; CI green.

## Dependencies
- [[EPIC-001]]/04 (#160) — chore(infra): enable Keycloak self-registration for seller applicants
- [[EPIC-011]]/01 (#61) — feat(frontend): seller application form and status page
- [[EPIC-013]]/01 (#63) — feat(frontend): admin seller application review
- [[EPIC-011]]/03 (#53) — feat(frontend): seller product list, detail and form
- [[EPIC-011]]/05 (#86) — feat(frontend): create, edit, submit and cancel inbound shipments
- [[EPIC-012]]/01 (#89) — feat(frontend): warehouse inbound list, detail, receive and cancel
- [[EPIC-012]]/02 (#90) — feat(frontend): inspection screen with unit barcodes
- [[EPIC-012]]/03 (#97) — feat(frontend): put-away screen
- [[EPIC-011]]/08 (#113) — feat(frontend): create a fulfillment order
- [[EPIC-011]]/07 (#111) — feat(frontend): seller fulfillment order list, detail, cancel and retry
- [[EPIC-012]]/05 (#116) — feat(frontend): warehouse order lists (to pick, to pack, to ship), detail and cancel
- [[EPIC-012]]/06 (#117) — feat(frontend): picking screen
- [[EPIC-012]]/07 (#118) — feat(frontend): packing and shipping screens
- [[EPIC-006]]/11 (#106) — feat(inventory): consume stock on picking and track packing/shipping (standard orders)
- [[EPIC-004]]/04 (#66) — chore(warehouse): dev seed with the default warehouse, locations and sample staff
- [[EPIC-003]]/06 (#71) — feat(seller): seller list, own profile and admin profile update
- [[EPIC-003]]/05 (#68) — chore(seller): narrow the seller-provisioning client so it cannot grant ADMIN (ADR-0017 B1)

## Definition of done
- One PR for this issue only, description contains `Closes #<this issue>`; branch `feature/<issue-no>-e2e-mvp` (or `chore/...`).
- If a product decision is unclear or tests fail, comment on this issue instead of opening a PR.
