# ADR 0016: UI component library: Mantine 9 with mantine-datatable and @mantine/form

- **Status:** Accepted
- **Date:** 2026-10-07
- **Decided by:** Product owner (proposed by: `architect`)

## Context

ADR-0010 decided on one React + TypeScript SPA (Vite, React Router, TanStack Query) using a ready-made component library and deferred the choice to this ADR. The UI needs:
- **Data-heavy screens** (products, shipments, inventory, orders, tasks, audit): server-side pagination, sorting and filtering matching `architecture/api-conventions.md`.
- **Forms** with validation (shipments with packages, fulfillment orders with recipient data).
- **Date range pickers**, **photo/PDF upload** (ADR-0011), notifications, modals, multi-step flows, simple charts (stock dashboards).
- **Tablet-first warehouse screens** with large touch targets (ADR-0010).
- Light and dark themes; no paid components; easy, consistent code for AI agents.

Versions verified October 2026: `@mantine/core` **9.7.1** (MIT; Mantine 9.0 released March 2026; peer dependency `react ^19.2.0`), `@mantine/form` 9.7.1 (supports Standard Schema validators), `mantine-datatable` **9.4.0** (MIT; peer `@mantine/core >=9.0`).

## Options

### Option 1: Mantine 9 (chosen)
- **Pros:** Everything needed is free and MIT: core components incl. `Stepper`, `@mantine/dates` (incl. range pickers), `@mantine/dropzone`, `@mantine/notifications`, `@mantine/modals`, `@mantine/charts` (Recharts 3), `@mantine/form`. Styling via CSS Modules and CSS variables (no runtime CSS-in-JS); light/dark built in; `size`/`radius` props make large touch targets easy. Well-typed, consistent API.
- **Cons:** Smaller community than MUI or shadcn/ui; strong dependence on one lead maintainer; core `Table` is markup only, so a data table needs the third-party `mantine-datatable`. Requires React 19.2+.

### Option 2: shadcn/ui + Base UI + Tailwind CSS + TanStack Table (runner-up)
- **Pros:** Very popular; code is copied into the project (full control); TanStack Table is a powerful headless table.
- **Cons:** Much more assembly (tables, date ranges, upload, notifications built from parts); Tailwind adds a second styling paradigm; more room for agents to produce inconsistent UI.

### Option 3: MUI 9
- **Pros:** Largest community; mature.
- **Cons:** The free DataGrid allows only single-column sorting/filtering and caps pages at 100 rows; advanced grid features are paid (Pro/Premium).

### Option 4: Ant Design 6
- **Pros:** Rich data components.
- **Cons:** Dense desktop look, less suited to tablets; its own form model.

### Option 5: Chakra UI 3
- **Pros:** Accessible, flexible styling.
- **Cons:** No data grid; ecosystem confusion between v2 and v3.

Form handling (exactly one approach, so agents do not mix them):
- **`@mantine/form` + Zod via Standard Schema (chosen):** binds directly to Mantine inputs (`getInputProps`), including Select and date pickers, without wrapper components; one fewer dependency.
- **React Hook Form + Zod:** larger community and uncontrolled-input performance, but Mantine's controlled inputs (Select, DatePicker, …) need `Controller` wrappers everywhere. Not needed at our form sizes.

## Decision

Use **Mantine 9** (`@mantine/*` 9.x, all packages on the same version) on **React 19.2+**:
- Packages: `@mantine/core`, `@mantine/hooks`, `@mantine/dates`, `@mantine/dropzone`, `@mantine/notifications`, `@mantine/modals`, `@mantine/form`, and `@mantine/charts` when dashboards are built.
- **Tables:** `mantine-datatable` 9.x for all lists, used **only through one shared `DataTable` wrapper component** in the frontend that maps page/size/sort/filter state to the API conventions (`page`, `size`, `sort=field,dir`, `PagedModel` response) and to TanStack Query. `mantine-react-table` is not used (not Mantine 9 ready).
- **Forms:** `@mantine/form` with **Zod** schemas (Standard Schema) only; React Hook Form is not used. Server-side Problem Details `errors[]` (api-conventions section 5) are mapped onto form fields by one shared helper.
- **Theme:** defined **once** (`MantineProvider` theme: colors, fonts, radius, default component sizes), supporting light and dark color schemes; no per-screen custom colors or inline style overrides.
- **Touch targets:** warehouse screens (`/warehouse/...`) use a larger default size (`lg`), and every interactive element is at least **44 × 44 CSS px** (primary task actions such as "Confirm pick" at least 48 px high).
- Uploads use `@mantine/dropzone`, restricted client-side to the types and size from ADR-0011 (server still validates).

## Consequences

- **Positive:** One coherent, free component set covering all v1 needs; zero-runtime styling; simple, consistent patterns for frontend agents (one table wrapper, one form approach, one theme).
- **Negative / accepted risks:** Smaller community and maintainer concentration; `mantine-datatable` is a third-party package whose upgrades may lag Mantine major versions; Mantine major upgrades touch many screens (mitigated by the shared wrappers).
- **Revisit when:** Mantine or `mantine-datatable` stops being maintained or lags a Mantine major release by more than about six months; or table needs exceed `mantine-datatable` (then consider TanStack Table behind the same wrapper).

## Open questions

- None.
