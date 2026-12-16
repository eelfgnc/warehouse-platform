GitHub issue: #47

# chore(infra): fixed IDs for the sample Keycloak users

> Epic: [[EPIC-001]] · Proposed sprint: 1 · Phase: MVP · Parallel group: C · Area: `infra`

## Goal
Give the four sample realm users fixed Keycloak user IDs so that dev seeds in seller-service and warehouse-service can link their records to them (the token `sub`).

## Related documents
- `architecture/use-cases/phase-4-decisions.md` (binding; wins over older documents)

## Scope
- `infra/keycloak/warehouse-realm.json`: add `id` to the sample users: seller `00000000-0000-7000-8000-000000000201`, admin `...0202`, manager `...0203`, worker `...0204` (all with prefix `00000000-0000-7000-8000-000000000`).
- Set the marker attribute `staff_record_id` (ADR-0017 B.3) on the sample manager to `00000000-0000-7000-8000-000000000301` and on the sample worker to `...0302`; these are the staff record IDs that the warehouse dev seed ([[EPIC-004]]/04 (#66)) creates.
- `infra/README.md`: list the user IDs and staff record IDs next to the sample users and state which dev seeds use them.

## Out of scope
- Narrowing the provisioning clients (seller and warehouse issues of ADR-0017 B1).
- Any service code or seed.

## Decisions for this issue
Open points of the use cases decided here (phase-4 decision TL-28); do not decide differently without asking the orchestrator.

- Fixed sample user IDs are a dev-only convenience (not in a design document). They let warehouse-service seed staff memberships for the sample manager/worker (it authorises from its own membership data, ADR-0017 A5) and seller-service seed the sample seller profile.

## Acceptance criteria
- [ ] After `down -v` and `up`, a token of each sample user (dev-cli password grant) carries the listed `sub`.
- [ ] The admin console shows `staff_record_id` `...0301` on the sample manager and `...0302` on the sample worker; the attribute stays admin-only (not in tokens, not user-editable).
- [ ] Existing attributes, roles and passwords of the sample users are unchanged.
- [ ] `infra/README.md` documents the IDs; no personal data is added.

## Dependencies
- #30 — chore(infra): catalog-service compose profile

## Definition of done
- One PR for this issue only, description contains `Closes #<this issue>`; branch `feature/<issue-no>-fixed-sample-user-ids` (or `chore/...`).
- If a product decision is unclear or tests fail, comment on this issue instead of opening a PR.
