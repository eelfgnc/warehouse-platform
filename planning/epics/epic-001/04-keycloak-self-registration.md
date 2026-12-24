GitHub issue: #160

# chore(infra): enable Keycloak self-registration for seller applicants

> Epic: [[EPIC-001]] · Proposed sprint: 2 · Phase: MVP · Parallel group: J · Area: `infra`

## Goal
Let applicants register themselves in Keycloak (services README B4, UC-SELLER-001 precondition) without gaining any role or admin-only attribute.

## Related documents
- `architecture/use-cases/seller/UC-SELLER-001.md` (UC-SELLER-001: Submit a seller application)
- `architecture/services/README.md`
- `architecture/adr/0008-authentication-and-authorization.md`
- `architecture/adr/0017-warehouse-scoped-staff-and-staff-management.md`
- `infra/README.md`
- `architecture/use-cases/phase-4-decisions.md` (binding; wins over older documents)

## Scope
- `infra/keycloak/warehouse-realm.json`: `registrationAllowed: true`, `registrationEmailAsUsername: false` (changed by #210), `verifyEmail: false` (dev; no e-mail in v1), `loginWithEmailAllowed: true`.
- Registered users get **no** realm role beyond Keycloak's default composite (`default-roles-warehouse` with `offline_access`, `uma_authorization`); `SELLER`, `ADMIN`, `WAREHOUSE_*` and `SERVICE` are not in the default roles.
- `seller_id`, `warehouse_ids` and `staff_record_id` stay admin-only in the user profile (view/edit `admin`), `unmanagedAttributePolicy` stays `ADMIN_EDIT`, so the registration form cannot set them.
- `infra/README.md`: how to register a test applicant; the verification steps below.

## Out of scope
- The applicant screens ([[EPIC-011]]/01 (#61)) and seller-service.
- E-mail verification for production.

## Decisions for this issue
Open points of the use cases decided here (phase-4 decision TL-28); do not decide differently without asking the orchestrator.

- Applicants choose a username (changed by #210: e-mail as username would also override staff usernames); e-mail verification is off in dev (no mail server in v1).

## Acceptance criteria
- [ ] After `down -v` and `up`, the login page shows a "Register" link; a new user registers with username, e-mail and password and can sign in to `warehouse-spa`.
- [ ] The new user's access token has a `roles` claim with only Keycloak default roles and no `seller_id`, `warehouse_ids` or `staff_record_id` claim.
- [ ] A registration request (or account-console update) that posts `seller_id`, `warehouse_ids` or `staff_record_id` does not store them (checked with a scripted request documented in `infra/README.md`, or an automated check if one is added).
- [ ] Existing sample users, clients and roles are unchanged.

## Dependencies
- [[EPIC-001]]/01 (#47) — chore(infra): fixed IDs for the sample Keycloak users
- Serialization only (both edit `infra/`; start after it is merged): [[EPIC-009]]/01 (#62) — feat(activity): activity-service technical skeleton and compose profile

## Definition of done
- One PR for this issue only, description contains `Closes #<this issue>`; branch `feature/<issue-no>-keycloak-self-registration` (or `chore/...`).
- If a product decision is unclear or tests fail, comment on this issue instead of opening a PR.
