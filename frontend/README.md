# Frontend

One React + TypeScript SPA with role-based areas (ADR-0010). Vite 8, Mantine 9 (ADR-0016), React Router,
TanStack Query, `react-oidc-context` (Keycloak, Authorization Code + PKCE, ADR-0008).

## Run

Requires Node from `../.nvmrc` (22.x). Keycloak (realm `warehouse`, client `warehouse-spa`) must run on
http://localhost:8180 (see `infra/`).

```bash
cd frontend
npm ci
cp .env.example .env.local   # optional; defaults match the local Compose stack
npm run dev                  # http://localhost:5173
```

## Configuration (Vite env vars)

| Variable                             | Default                                  | Purpose                     |
| ------------------------------------ | ---------------------------------------- | --------------------------- |
| `VITE_OIDC_AUTHORITY`                | `http://localhost:8180/realms/warehouse` | Keycloak realm URL          |
| `VITE_OIDC_CLIENT_ID`                | `warehouse-spa`                          | Public client               |
| `VITE_OIDC_REDIRECT_URI`             | current origin + `/`                     | Login callback              |
| `VITE_OIDC_POST_LOGOUT_REDIRECT_URI` | current origin + `/`                     | After logout                |
| `VITE_GATEWAY_URL`                   | `http://localhost:8080`                  | Dev-proxy target for `/api` |

## Scripts

| Script                              | Description                                                                                                                      |
| ----------------------------------- | -------------------------------------------------------------------------------------------------------------------------------- |
| `npm run dev` / `build` / `preview` | Dev server, production build, preview                                                                                            |
| `npm run lint`                      | ESLint + Prettier check (`npm run format` fixes formatting)                                                                      |
| `npm run typecheck`                 | `tsc` in strict mode                                                                                                             |
| `npm test`                          | Vitest, single run with coverage; fails below the 75% line threshold from `vite.config.ts` (same as CI)                          |
| `npm run test:watch`                | Vitest in watch mode                                                                                                             |
| `npm run generate:api`              | Generates types from `services/*/openapi.json` into `src/api/generated/` (committed; no-op until a service publishes a document) |

## Structure

- `src/auth`: OIDC config, route guards (`RequireAuth`, `RequireRole`), roles and landing-area mapping.
- `src/api`: API client layer (`openapi-fetch` + bearer middleware); generated types live in `src/api/generated`.
- `src/components`: app shell, loading / empty / error state components.
- `src/pages`: area placeholders (`/seller`, `/warehouse`, `/warehouse/manager`, `/admin`), access denied.

## Roles and areas

Roles come from the flat `roles` claim of the access token. Landing area precedence: `ADMIN` > `WAREHOUSE_MANAGER` >
`WAREHOUSE_WORKER` > `SELLER`. A user without a known role sees "Access denied". The UI only hides; the backend enforces.
Tokens are kept in memory only (a page reload signs in again silently through the Keycloak session and returns to the requested page; a failed silent renew triggers a new sign-in). PKCE state lives in `sessionStorage`.
