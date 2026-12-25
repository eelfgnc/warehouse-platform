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
- `src/api`: API client layer (`openapi-fetch` + bearer middleware); generated types live in `src/api/generated`. `api/outcome` tells the error code of a failed command and whether it may have been carried out all the same.
- `src/components`: app shell, loading / empty / error state components, shared `DataTable`, `ProductPicker` and `UnsavedChangesGuard`.
- `src/lists`: URL-synced list state and date-range filter.
- `src/pages`: areas (`/seller`, `/warehouse`, `/warehouse/manager`, `/admin`) with their routes, and the welcome page. Finished screens are listed as `screens` of their area in `src/auth/roles.ts`, which feeds the navigation and the start page of the area.
- `src/notifications`: notification bell in the header (unread count, polled every 60 s) and the list at `/notifications`, for every signed-in user; `/warehouse/notifications` is the same page with touch sizes (UC-ACTIVITY-007).
- `src/history`: the seller's activity history (UC-ACTIVITY-002), a panel on the product, shipment and order pages: `<HistoryPanel resourceType="..." resourceId={...} />`. Actors appear as roles only; an action without a wording shows as "Other activity".
- `src/profile`: the seller's company profile under `/seller/profile` (UC-SELLER-008).
- `src/orders/Staff*`: the staff view of fulfillment orders under `/warehouse/orders` (UC-FULFILLMENT-009): the lists to pick, to pack and to ship, the detail with the pick list, picking with unit barcode scans under `:orderId/pick` for workers and managers (`Pick*` files, UC-FULFILLMENT-010), and cancelling for managers and admins (UC-FULFILLMENT-003). Staff names are found through `/staff-members` (managers and admins), otherwise a short user ID is shown.
- `src/orders/Pack*`, `Ship*`: recording the parcel of a picked order under `/warehouse/orders/:orderId/pack` (UC-FULFILLMENT-011, with optional photos) and shipping a packed one with carrier and tracking number under `:orderId/ship` (UC-FULFILLMENT-012), for workers and managers; the lists to pack and to ship lead there and back.
- `src/attachments`: photos and PDFs (UC-ATTACHMENT-001 to 003), free of order or shipment knowledge: `useAttachmentUploads` with `AttachmentUploader` for a form that is not sent yet (groups, checks before the upload, retry, cancel, remove = delete; the form sends `ids(group)`, waits while `problem()` says so, and calls `keep` or `markInvalid` after a failure), and `AttachmentGallery` to show the files of a record by their IDs with an authenticated download.
- `src/tasks`: warehouse tasks under `/warehouse/tasks` (UC-WAREHOUSE-025 to 027): a worker's own tasks, the board of managers and admins, detail, start and assign. `links.ts` maps a task type to its work screen.
- `src/products`: product screens (UC-CATALOG-001 to 004) and the reference for a feature folder: `api.ts` (TanStack Query hooks on the generated types), pages, form, and tests against a stubbed `fetch`.
- `src/inbound`: inbound shipments. Seller: list and detail (UC-INBOUND-006), draft form, submit and cancel (UC-INBOUND-001 to 004). `serializedUnits.ts` holds the limit of 5,000 serialized units per shipment (TL-12a) for the draft form, the receipt and the submit dialog. `UnsavedChangesGuard` (in `src/components`) needs a data router (as in `App.tsx`). Staff (`Staff*` files, under `/warehouse/inbound-shipments`): list and detail (UC-INBOUND-007), recording the receipt (UC-INBOUND-008), the inspection (UC-INBOUND-009) and the put away (UC-INBOUND-010, all three for workers and managers), the printable list of unit barcodes and cancelling (UC-INBOUND-005, managers and admins).
- `src/orders`: the seller's fulfillment orders under `/seller/orders` (UC-FULFILLMENT-001 to 004): the new order form, list, detail, cancel and "Try again" for on-hold orders. The reservation result arrives asynchronously; the detail has a "Refresh" button and does not poll.
- `src/stock`: the seller's stock totals per product under `/seller/stock` (UC-INVENTORY-001) and serialized units with their status history under `/seller/stock/units` (UC-INVENTORY-002). Read only; no warehouse or location data. Staff (`Staff*` files, under `/warehouse/stock`, UC-INVENTORY-003): stock items per product and location, and units found by a scanned barcode with their location and history; `?locationId=` is what a location page links to.
- `src/sellers`: sellers for staff (UC-SELLER-006, 007, 009): read only under `/warehouse/sellers`, with editing and the provisioning retry for admins under `/admin/sellers`.
- `src/applications`: admin review of seller applications (UC-SELLER-003 to 005).
- `src/staff`: staff accounts (UC-WAREHOUSE-010, 011): admins create, read and maintain them under `/admin/staff` (UC-WAREHOUSE-012 to 016: correction, warehouses, deactivation, password reset, provisioning retry), managers read the staff of their warehouses under `/warehouse/manager/staff`. Managers and admins record and remove absences under `.../staff/:id/absences`, workers and managers read their own under `/warehouse/absences` (UC-WAREHOUSE-018 to 020). A one-time password never enters the query or mutation cache.
- `src/audit`: the audit log for managers and admins under `/warehouse/manager/audit-log` (UC-ACTIVITY-003): filters in the address, one entry in a drawer. Actions, resource types and `details` are shown generically, so new ones need no change.
- `src/locations`: warehouse locations for staff under `/warehouse/locations` (UC-WAREHOUSE-006 to 009); workers read only.

## Roles and areas

Roles come from the flat `roles` claim of the access token. Landing area precedence: `ADMIN` > `WAREHOUSE_MANAGER` >
`WAREHOUSE_WORKER` > `SELLER`. A user without a known role lands in `/apply` (`src/applicant`): the seller application form or the status of the application. Visitors who open `/` see a welcome page with "Sign in" and "Register" (`prompt=create`); every other address goes straight to the sign-in. The UI only hides; the backend enforces.
Tokens are kept in memory only (a page reload signs in again silently through the Keycloak session and returns to the requested page; a failed silent renew triggers a new sign-in). PKCE state lives in `sessionStorage`.

## Lists, tables and errors (shared building blocks)

Every list screen uses the same pieces (ADR-0016, `architecture/api-conventions.md` sections 5 and 6):

- `components/DataTable`: the only table wrapper (on `mantine-datatable`). It shows the shared loading, error and empty states (`emptyAction` for a call to action), keeps the loaded rows and shows the error above them when a refetch fails, maps the 1-based pager and sort status of the library to the API's 0-based `page`, `size` and `sort=field,dir`, and optionally supports row selection (`selection`) and clickable rows (`onRowClick`). Rows are keyed by `id`; pass `idAccessor` when the key has another name (e.g. `productId`). A sortable column sorts by its `accessor`, or by `sortKey` when the API field differs. In `/warehouse/...` the sort headers, rows, links in rows, selection checkboxes, pager buttons and page-size selector are at least 44 px. The other small controls there (close, clear and pill-remove buttons) are enlarged in `theme.module.css`.
- `lists/useListState`: page, size, sort and filters kept in the URL (`?page=2&size=50&sort=sku,asc&status=NEW&status=DONE`; the URL page is 1-based). Filters are declared with `singleFilter`, `multiFilter` (optionally with the allowed values, so unknown values in the URL are dropped) and `dateFilter`; `query` is typed from them and goes straight into the API client. `tableProps` (`state` + `onStateChange`) is spread onto `DataTable` and writes page, size and sort in one navigation; `setFilters` changes several filters in one navigation and resets to the first page. Default sort follows TL-13 (`createdAt desc` unless the list has a natural order). Define the options as a module constant.
- Date filters: filters on **instants** (`createdFrom` / `createdTo`, inclusive from, exclusive to) use `dateFilter('start')` and `dateFilter('end-exclusive')`: the picked calendar day is sent as the start of that day, and for the end as the start of the next day, in the user's time zone (`toInstant`). Filters on **dates** (absence periods, overlap semantics applied by the server, TL-13) use `dateFilter()` and send `YYYY-MM-DD` as is. `lists/DateRangeFilter` is the pair of date inputs: typed text stays local and is reported on blur or Enter, only as a finished range whose end is not before its start (an inverted range shows an error and never reaches the URL or the API).
- `api/problem`, `api/problemMessages`, `api/problemForm`: `unwrap()` turns an API-client result into data (a `204` returns `undefined`) or throws an `ApiError`; `errorMessage()` gives a friendly English message per problem `code` (fallback: by HTTP status), `errorCorrelationId()` the id for bug reports (from the problem body, else the `X-Correlation-Id` header). `applyProblemToForm(form, error, knownFields)` takes any thrown value: it sets `errors[]` entries for known fields on the `@mantine/form` form (`knownFields` are form paths, `*` stands for an array index, e.g. `lines.*.quantity`, or a predicate) and returns the messages to show as a form-level alert (unknown fields, a problem without `errors[]` such as `409 DUPLICATE_SKU`, network failures).
- `auth/areaPath`: `isWarehousePath()` / `useTouchMode()` decide the touch-friendly sizes (`/warehouse` or `/warehouse/...`, not `/warehouse-foo`).
- `src/styles.ts`: all library CSS is imported as layers (`*.layer.css`); import further library styles the same way.

The sample below is what `src/lists/DataTableList.test.tsx` runs (page, page size, sort and date range really change):

```tsx
import { useQuery } from '@tanstack/react-query';
import { unwrap } from '../api/problem';
import { DataTable } from '../components/DataTable';
import { DateRangeFilter } from '../lists/DateRangeFilter';
import { dateFilter, multiFilter, useListState } from '../lists/useListState';

const LIST_OPTIONS = {
  defaultSort: { field: 'createdAt', direction: 'desc' },
  allowedSortFields: ['createdAt', 'sku'],
  filters: {
    status: multiFilter(['NEW', 'DONE'] as const),
    createdFrom: dateFilter('start'),
    createdTo: dateFilter('end-exclusive'),
  },
} as const;

function ProductList() {
  const list = useListState(LIST_OPTIONS);
  const products = useQuery({
    queryKey: ['products', list.query],
    queryFn: async () =>
      unwrap(await catalogApi.GET('/products', { params: { query: list.query } })),
    placeholderData: (previous) => previous,
  });
  return (
    <>
      <DateRangeFilter
        value={{ from: list.filters.createdFrom, to: list.filters.createdTo }}
        onChange={(range) => list.setFilters({ createdFrom: range.from, createdTo: range.to })}
      />
      <DataTable
        label="Products"
        columns={[{ accessor: 'sku', title: 'SKU', sortable: true }]}
        data={products.data}
        isLoading={products.isLoading}
        isFetching={products.isFetching}
        error={products.error}
        onRetry={() => void products.refetch()}
        {...list.tableProps}
      />
    </>
  );
}
```

Form submit: any failure goes through `applyProblemToForm`; show the returned messages as a form-level alert.

```tsx
try {
  unwrap(await catalogApi.POST('/products', { body: form.getValues() }));
} catch (e) {
  setFormErrors(applyProblemToForm(form, e, ['sku', 'name', 'lines.*.quantity']));
}
```
