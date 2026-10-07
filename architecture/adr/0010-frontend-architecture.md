# ADR 0010: Frontend architecture: one React SPA with role-based areas, Vite, generated OpenAPI client

- **Status:** Accepted
- **Date:** 2026-10-07
- **Decided by:** Product owner (proposed by: `architect`)

## Context

Two very different user groups use the web UI: **sellers** (catalog, inbound shipments, inventory, fulfillment orders) and **warehouse staff** (task lists for receiving, inspection, put away, picking, packing; supervision; administration). A mobile warehouse app and barcode scanning are on the roadmap, so staff screens must work on tablets. The stack is fixed to React + TypeScript (ADR-0002). Frontend and backend agents work in parallel and need a shared, typed API contract.

## Options

Application split:
### Option 1: One SPA with role-based areas (chosen)
- **Pros:** One build, one login, shared components and API client; simplest to run locally.
- **Cons:** Bundle contains both areas (mitigated by route-based code splitting); role checks needed in the UI.

### Option 2: Two SPAs (seller portal, warehouse console)
- **Pros:** Clear separation, independent releases.
- **Cons:** Duplicated setup, auth and components; two dev servers; little benefit at this size.

### Option 3: Micro-frontends
- **Cons:** Significant complexity; no benefit for one team.

Build tool: **Vite 8 (chosen)** — fast, standard for SPAs, supports the pinned Node 22 line (requires 20.19+ / 22.12+). **Next.js** — server rendering is unnecessary for a logged-in back-office app and requires a Node server. Create React App is deprecated.

API client: **openapi-typescript + openapi-fetch (chosen)** — generates types only, tiny runtime, no Java needed. **Orval** — also generates TanStack Query hooks, more generated code to review. **OpenAPI Generator** — Java-based, verbose output.

## Decision

- One SPA in `frontend/`: React + TypeScript (strict), Vite 8, React Router, TanStack Query for server state; no global state library in v1.
- Areas by route: `/seller/...` and `/warehouse/...` (plus `/admin/...`), each lazily loaded; navigation and routes are shown according to the `roles` claim. **The UI hides, the backend enforces** (ADR-0008).
- Authentication with a vendor-neutral OIDC library (`oidc-client-ts` / `react-oidc-context`), Authorization Code + PKCE; tokens kept in memory, not `localStorage`.
- Calls go only to the gateway at relative path `/api/v1/...` with `Authorization: Bearer`; the Vite dev server proxies `/api` to the gateway.
- **API contract:** each service commits its OpenAPI document (`services/<name>-service/openapi.json`, produced by springdoc-openapi 3.x for Spring Boot 4; CI fails if it is out of date, ADR-0013). The frontend generates TypeScript types from these files with a script; generated files are committed.
- Staff screens are responsive and touch-friendly (tablet first).
- UI components: a **ready-made UI component library** (buttons, forms, data tables, layout) is used instead of hand-built components. **Which library is deferred** to a follow-up ADR after research; no component library is added before that ADR is accepted.
- Tests: Vitest + React Testing Library; ESLint + Prettier; TypeScript type check.

## Consequences

- **Positive:** Single, simple app; typed end-to-end contract; frontend can be built against the committed contract before the backend is finished.
- **Negative / accepted risks:** Tokens in browser memory (XSS must be prevented: no `dangerouslySetInnerHTML`, strict CSP later).
- **Revisit when:** The native/mobile warehouse app is started, or security requirements call for a backend-for-frontend.

## Open questions

- None. The UI component library is decided in [ADR-0016](0016-ui-component-library.md).
