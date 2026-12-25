import { MantineProvider } from '@mantine/core';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { render, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { useAuth } from 'react-oidc-context';
import { createMemoryRouter, RouterProvider } from 'react-router-dom';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { AppRoutes } from '../routes';
import { fakeAuth } from '../test/auth';
import { theme } from '../theme';
import type { StaffHistoryEntry, StaffStockItem, StaffUnit, StaffUnitDetail } from './staffTypes';

vi.mock('react-oidc-context', () => ({ useAuth: vi.fn(), hasAuthParams: () => false }));
// Mantine scrolls to the chosen option of a select, which jsdom does not implement.
Element.prototype.scrollIntoView ??= () => {};

const WH = '0198c0de-0000-7000-8000-000000000401';
const SELLER = '0198c0de-0000-7000-8000-000000000301';
const PRODUCT = '0198c0de-0000-7000-8000-000000000501';
const LOCATION = '0198c0de-0000-7000-8000-000000000601';
const UNIT_ID = '0198c0de-0000-7000-8000-000000000701';
const ACTOR = 'aaaaaaaa-0000-4000-8000-000000000001';
const ITEMS = '/api/v1/stock-items';
const UNITS = '/api/v1/ops/inventory-units';

const ITEM: StaffStockItem = {
  stockItemId: 'si-1',
  productId: PRODUCT,
  sku: 'PHONE-1',
  sellerId: SELLER,
  trackingMode: 'SERIALIZED',
  warehouseId: WH,
  locationId: LOCATION,
  locationCode: 'A-01',
  onHand: 1200,
  reserved: 2,
  available: 1198,
  lastMovementAt: '2026-12-02T10:00:00.000Z',
};
// what inventory has not heard of yet is missing
const UNNAMED: StaffStockItem = {
  stockItemId: 'si-2',
  productId: 'p-2',
  sellerId: SELLER,
  trackingMode: 'QUANTITY',
  warehouseId: WH,
  locationId: 'loc-2',
  onHand: 0,
  reserved: 0,
  available: 0,
};

const UNIT: StaffUnit = {
  unitId: UNIT_ID,
  barcode: 'IU0000012345',
  manufacturerSerial: 'SN-77',
  productId: PRODUCT,
  sku: 'PHONE-1',
  sellerId: SELLER,
  status: 'AVAILABLE',
  warehouseId: WH,
  locationId: LOCATION,
  locationCode: 'A-01',
  updatedAt: '2026-12-02T10:00:00.000Z',
};
const PICKED: StaffUnit = {
  ...UNIT,
  unitId: 'u-2',
  barcode: 'IU0000099999',
  status: 'PICKED',
  locationId: undefined,
  locationCode: undefined,
};

const entry = (index: number): StaffHistoryEntry => ({
  fromStatus: 'AVAILABLE',
  toStatus: 'AVAILABLE',
  cause: 'MOVE',
  causeId: `move-${index}`,
  occurredAt: '2026-12-02T10:00:00.000Z',
  warehouseId: WH,
  locationId: LOCATION,
  locationCode: 'A-01',
  actorUserId: ACTOR,
});
const DETAIL: StaffUnitDetail = {
  ...UNIT,
  status: 'RETURNED_TO_SELLER',
  locationId: undefined,
  locationCode: undefined,
  reservationId: 'res-1',
  quarantineLotId: 'lot-1',
  history: [
    {
      toStatus: 'AVAILABLE',
      cause: 'PUT_AWAY',
      causeId: 'shipment-1',
      occurredAt: '2026-12-01T10:00:00.000Z',
      warehouseId: WH,
      locationId: LOCATION,
      locationCode: 'A-01',
      actorUserId: ACTOR,
    },
    {
      fromStatus: 'QUARANTINED',
      toStatus: 'RETURNED_TO_SELLER',
      cause: 'RETURN_SHIPPED',
      occurredAt: '2026-12-03T10:00:00.000Z',
      warehouseId: WH,
    },
  ],
};

type Reply = { status?: number; body: unknown };
const paged = (content: unknown[], totalElements = content.length): Reply => ({
  body: {
    content,
    page: { number: 0, size: 20, totalElements, totalPages: totalElements ? 1 : 0 },
  },
});
const problem = (status: number, code: string): Reply => ({
  status,
  body: { status, code, title: code },
});

const calls: URL[] = [];
let items: () => Reply;
let units: (search: URLSearchParams) => Reply | Promise<Reply>;
let detail: () => Reply;

function answer(url: URL): Reply | Promise<Reply> {
  const path = url.pathname;
  if (path === ITEMS) return items();
  if (path === UNITS) return units(url.searchParams);
  if (path === `${UNITS}/${UNIT_ID}`) return detail();
  if (path === '/api/v1/warehouses') return paged([{ id: WH, code: 'WH1', name: 'Main' }]);
  if (path === `/api/v1/warehouses/${WH}`) return { body: { id: WH, code: 'WH1', name: 'Main' } };
  if (path === `/api/v1/sellers/${SELLER}`) return { body: { companyName: 'Acme Goods' } };
  const location = { id: LOCATION, code: 'A-01', warehouseId: WH, type: 'STORAGE', active: true };
  if (path === '/api/v1/locations') return paged([location]);
  if (path === `/api/v1/locations/${LOCATION}`) {
    return {
      body: {
        ...location,
        createdAt: '2026-12-01T10:00:00.000Z',
        updatedAt: '2026-12-01T10:00:00.000Z',
        version: 1,
      },
    };
  }
  const product = { id: PRODUCT, sku: 'PHONE-1', name: 'Phone' };
  if (path === '/api/v1/products') return paged([product]);
  if (path === `/api/v1/products/${PRODUCT}`) return { body: product };
  if (path === '/api/v1/staff-members') return paged([{ id: 's-9' }]);
  if (path === '/api/v1/staff-members/s-9') {
    return { body: { id: 's-9', keycloakUserId: ACTOR, firstName: 'Pat', lastName: 'Sample' } };
  }
  return problem(404, 'RESOURCE_NOT_FOUND');
}

beforeEach(() => {
  calls.length = 0;
  items = () => paged([ITEM, UNNAMED]);
  units = () => paged([UNIT, PICKED]);
  detail = () => ({ body: DETAIL });
  vi.stubGlobal('fetch', async (request: Request) => {
    const url = new URL(request.url);
    calls.push(url);
    const reply = await answer(url);
    return new Response(JSON.stringify(reply.body), {
      status: reply.status ?? 200,
      headers: { 'Content-Type': 'application/json' },
    });
  });
});

const sentTo = (path: string) => calls.filter((c) => c.pathname === path);
const last = (path: string) => sentTo(path).at(-1)?.searchParams;

function open(path: string, roles: string[] = ['WAREHOUSE_WORKER']) {
  vi.mocked(useAuth).mockReturnValue(fakeAuth({ roles }));
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  const router = createMemoryRouter([{ path: '*', element: <AppRoutes /> }], {
    initialEntries: [path],
  });
  render(
    <MantineProvider theme={theme}>
      <QueryClientProvider client={client}>
        <RouterProvider router={router} />
      </QueryClientProvider>
    </MantineProvider>,
  );
  return router;
}

const table = (name: string) => screen.findByRole('region', { name });
const barcodeField = () => screen.findByRole('textbox', { name: 'Barcode' });

describe('staff stock items', () => {
  it('lists stock per product and location, with what is not known yet', async () => {
    open('/warehouse/stock');
    const region = await table('Stock items');
    expect(await within(region).findAllByText('Acme Goods')).toHaveLength(2);
    expect(within(region).getByRole('link', { name: 'A-01' })).toHaveAttribute(
      'href',
      `/warehouse/locations/${LOCATION}`,
    );
    expect(within(region).getAllByRole('link', { name: 'Not known yet' })).toHaveLength(2);
    expect(within(region).getByText('1,198')).toBeInTheDocument();
    expect(
      within(region).getByRole('link', { name: 'View units of PHONE-1 at A-01' }),
    ).toHaveAttribute('href', `/warehouse/stock/units?productId=${PRODUCT}&locationId=${LOCATION}`);
    expect(last(ITEMS)?.get('sort')).toBe('createdAt,desc');
    // the server hides empty items and limits to the caller's warehouses
    expect(last(ITEMS)?.has('includeEmpty')).toBe(false);
    expect(last(ITEMS)?.has('warehouseId')).toBe(false);
  });

  it('includes empty stock items on request', async () => {
    items = () => paged([]);
    open('/warehouse/stock');
    expect(await screen.findByText('No stock')).toBeInTheDocument();
    expect(screen.getByText(/Empty stock items are hidden/)).toBeInTheDocument();

    await userEvent.click(screen.getByRole('button', { name: 'Include empty ones' }));
    await waitFor(() => expect(last(ITEMS)?.get('includeEmpty')).toBe('true'));
    expect(screen.getByRole('checkbox', { name: 'Show empty stock items' })).toBeChecked();
    expect(screen.queryByRole('button', { name: 'Include empty ones' })).not.toBeInTheDocument();

    await userEvent.click(screen.getByRole('checkbox', { name: 'Show empty stock items' }));
    await waitFor(() => expect(last(ITEMS)?.has('includeEmpty')).toBe(false));
  });

  it('shows the location that a location page links to, and clears it', async () => {
    items = () => paged([]);
    open(`/warehouse/stock?locationId=${LOCATION}&warehouseId=nonsense`);
    expect(await screen.findByText('No stock matches the filters')).toBeInTheDocument();
    expect(last(ITEMS)?.get('locationId')).toBe(LOCATION);
    expect(last(ITEMS)?.has('warehouseId')).toBe(false);
    await waitFor(() =>
      expect(screen.getByRole('combobox', { name: 'Location' })).toHaveValue('A-01 (WH1)'),
    );

    await userEvent.click(screen.getByRole('button', { name: 'Clear filters' }));
    await waitFor(() => expect(last(ITEMS)?.has('locationId')).toBe(false));
  });

  it('filters by warehouse, location, product and seller', async () => {
    const router = open('/warehouse/stock');
    await table('Stock items');

    await userEvent.click(screen.getByRole('combobox', { name: 'Warehouse' }));
    await userEvent.click(await screen.findByText('WH1 - Main', { selector: '[role="option"] *' }));
    await waitFor(() => expect(last(ITEMS)?.get('warehouseId')).toBe(WH));

    const location = screen.getByRole('combobox', { name: 'Location' });
    await userEvent.click(location);
    await userEvent.type(location, 'a-0');
    await waitFor(() => expect(last('/api/v1/locations')?.get('q')).toBe('A-0'));
    await userEvent.click(await screen.findByText('A-01', { selector: '[role="option"] *' }));
    await waitFor(() => expect(last(ITEMS)?.get('locationId')).toBe(LOCATION));

    const product = screen.getByRole('combobox', { name: 'Product' });
    await userEvent.click(product);
    await userEvent.type(product, 'pho');
    await waitFor(() => expect(last('/api/v1/products')?.get('q')).toBe('pho'));
    await userEvent.click(
      await screen.findByText('PHONE-1 · Phone', { selector: '[role="option"] *' }),
    );
    await waitFor(() => expect(last(ITEMS)?.get('productId')).toBe(PRODUCT));
    expect(product).toHaveValue('PHONE-1 · Phone');

    await userEvent.type(screen.getByRole('textbox', { name: 'Seller ID' }), `${SELLER}{Enter}`);
    await waitFor(() => expect(last(ITEMS)?.get('sellerId')).toBe(SELLER));

    // another warehouse has other locations
    await userEvent.click(screen.getByRole('combobox', { name: 'Warehouse' }));
    await userEvent.click(
      await screen.findByText('All warehouses', { selector: '[role="option"] *' }),
    );
    await waitFor(() => expect(router.state.location.search).not.toContain('warehouseId'));
    expect(router.state.location.search).not.toContain('locationId');
    expect(router.state.location.search).toContain('productId');
  });

  it('offers to try again after a failure', async () => {
    items = () => problem(503, 'SERVICE_UNAVAILABLE');
    open('/warehouse/stock');
    expect(await screen.findByRole('alert')).toHaveTextContent('temporarily unavailable');
    items = () => paged([ITEM]);
    await userEvent.click(screen.getByRole('button', { name: 'Try again' }));
    expect(await screen.findByRole('link', { name: 'A-01' })).toBeInTheDocument();
  });

  it('is not open to sellers', async () => {
    open('/warehouse/stock/units', ['SELLER']);
    expect(
      await screen.findByRole('heading', { name: /access denied|not allowed/i }),
    ).toBeVisible();
    expect(sentTo(UNITS)).toHaveLength(0);
  });

  it('is reached from a location', async () => {
    open(`/warehouse/locations/${LOCATION}`);
    expect(await screen.findByRole('link', { name: 'View stock' })).toHaveAttribute(
      'href',
      `/warehouse/stock?locationId=${LOCATION}`,
    );
    expect(screen.getByRole('link', { name: 'View units' })).toHaveAttribute(
      'href',
      `/warehouse/stock/units?locationId=${LOCATION}`,
    );
  });
});

describe('staff units', () => {
  it('takes one scan after the other without a touch', async () => {
    units = (search) => {
      const code = search.get('barcode');
      return paged([UNIT, PICKED].filter((u) => !code || u.barcode === code));
    };
    open('/warehouse/stock/units');
    const field = (await barcodeField()) as HTMLInputElement;
    expect(field).toHaveFocus();

    await userEvent.keyboard(`${UNIT.barcode}{Enter}`);
    await waitFor(() => expect(last(UNITS)?.get('barcode')).toBe(UNIT.barcode));
    await waitFor(() =>
      expect(screen.queryByRole('link', { name: PICKED.barcode })).not.toBeInTheDocument(),
    );
    expect(await screen.findByRole('link', { name: UNIT.barcode })).toBeInTheDocument();
    expect(field).toHaveFocus();
    expect(field.selectionStart).toBe(0);
    expect(field.selectionEnd).toBe(UNIT.barcode.length);

    // the scanner types over the selection
    await userEvent.keyboard(`${PICKED.barcode}{Enter}`);
    expect(field).toHaveValue(PICKED.barcode);
    expect(await screen.findByRole('link', { name: PICKED.barcode })).toBeInTheDocument();
    expect(screen.getByText('No location')).toBeInTheDocument();

    // the same unit again is read again: it may have been moved
    const before = sentTo(UNITS).length;
    await userEvent.keyboard(`${PICKED.barcode}{Enter}`);
    await waitFor(() => expect(sentTo(UNITS).length).toBe(before + 1));
  });

  it('never shows the previous unit while the next one is searched', async () => {
    let release: (reply: Reply) => void = () => {};
    units = (search) =>
      search.get('barcode') === 'IUSLOW'
        ? new Promise<Reply>((resolve) => (release = resolve))
        : paged([UNIT]);
    open(`/warehouse/stock/units?barcode=${UNIT.barcode}`);
    expect(await screen.findByRole('link', { name: UNIT.barcode })).toBeInTheDocument();

    const field = await barcodeField();
    await userEvent.clear(field);
    await userEvent.type(field, 'IUSLOW{Enter}');
    await waitFor(() => expect(last(UNITS)?.get('barcode')).toBe('IUSLOW'));
    expect(screen.queryByRole('link', { name: UNIT.barcode })).not.toBeInTheDocument();
    release(paged([]));
    expect(await screen.findByText('No unit with barcode IUSLOW')).toBeInTheDocument();
    expect(screen.getByText(/There is none in your warehouses/)).toBeInTheDocument();
  });

  it('lets a scan drop the filters that could hide the unit', async () => {
    units = () => paged([]);
    const router = open(`/warehouse/stock/units?status=LOST&locationId=${LOCATION}`);
    expect(await screen.findByText('No units match the filters')).toBeInTheDocument();
    expect(last(UNITS)?.get('status')).toBe('LOST');

    await userEvent.type(await barcodeField(), ' iu1 {Enter}');
    expect(await screen.findByText('No unit with barcode iu1')).toBeInTheDocument();
    expect(router.state.location.search).toBe('?barcode=iu1');
    // only the answer is left below the field
    expect(screen.queryByRole('combobox', { name: 'Warehouse' })).not.toBeInTheDocument();
    await userEvent.click(screen.getByRole('button', { name: 'Show all units and filters' }));
    await waitFor(() => expect(router.state.location.search).toBe(''));
    expect(screen.getByRole('combobox', { name: 'Warehouse' })).toBeInTheDocument();

    await userEvent.click(screen.getByRole('checkbox', { name: 'Returned to seller' }));
    await waitFor(() => expect(last(UNITS)?.get('status')).toBe('RETURNED_TO_SELLER'));
    await userEvent.click(await screen.findByRole('button', { name: 'Clear filters' }));
    await waitFor(() => expect(router.state.location.search).toBe(''));
    expect(await screen.findByText('No serialized units')).toBeInTheDocument();
  });

  it('shows where each unit is and opens one', async () => {
    open('/warehouse/stock/units');
    const region = await table('Serialized units');
    expect(await within(region).findAllByText('WH1')).toHaveLength(2);
    expect(within(region).getByText('A-01')).toBeInTheDocument();
    await userEvent.click(within(region).getByRole('link', { name: UNIT.barcode }));
    expect(await screen.findByRole('table', { name: 'History' })).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Back to units' })).toHaveAttribute(
      'href',
      '/warehouse/stock/units',
    );
  });

  it('shows a failed search', async () => {
    units = () => problem(400, 'VALIDATION_FAILED');
    open('/warehouse/stock/units?barcode=x');
    expect(await screen.findByRole('alert')).toHaveTextContent('not valid');
  });
});

describe('staff unit detail', () => {
  const rows = async () =>
    within(await screen.findByRole('table', { name: 'History' }))
      .getAllByRole('row')
      .slice(1);

  it('shows the facts and the history with location, cause and person', async () => {
    open(`/warehouse/stock/units/${UNIT_ID}`, ['WAREHOUSE_MANAGER']);
    const [newest, oldest] = await rows();
    expect(newest).toHaveTextContent('Return shipped to the seller-SystemIn quarantine');
    expect(newest).toHaveTextContent('Returned to seller-');
    expect(await within(oldest as HTMLElement).findByText('Pat Sample')).toBeInTheDocument();
    expect(oldest).toHaveTextContent('Put awayA-01Pat Sample-Availableshipment-1');

    const unit = screen.getByRole('table', { name: 'Unit' });
    expect(unit).toHaveTextContent('No location: the unit has left it');
    expect(unit).toHaveTextContent('Last warehouse');
    expect(unit).toHaveTextContent('res-1');
    expect(unit).toHaveTextContent('lot-1');
    expect(await within(unit).findByText('Acme Goods')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /entries/ })).not.toBeInTheDocument();
  });

  it('shows a long history in parts and short user IDs to workers', async () => {
    detail = () => ({
      body: {
        ...DETAIL,
        ...UNIT,
        reservationId: undefined,
        quarantineLotId: undefined,
        history: Array.from({ length: 45 }, (_, i) => entry(i)),
      },
    });
    open(`/warehouse/stock/units/${UNIT_ID}`);
    let shown = await rows();
    expect(shown).toHaveLength(20);
    expect(shown[0]).toHaveTextContent('move-44');
    expect(shown[0]).toHaveTextContent('User aaaaaaaa');
    expect(sentTo('/api/v1/staff-members')).toHaveLength(0);

    await userEvent.click(screen.getByRole('button', { name: 'Show all 45 entries' }));
    shown = await rows();
    expect(shown).toHaveLength(45);
    expect(shown[44]).toHaveTextContent('move-0');
    await userEvent.click(screen.getByRole('button', { name: 'Show the latest 20 only' }));
    expect(await rows()).toHaveLength(20);
    expect(screen.queryByText('Reservation ID')).not.toBeInTheDocument();
  });

  it('gives the same answer for an unknown unit and one of another warehouse', async () => {
    detail = () => problem(404, 'RESOURCE_NOT_FOUND');
    open(`/warehouse/stock/units/${UNIT_ID}`);
    expect(await screen.findByRole('alert')).toHaveTextContent('could not find');
    expect(screen.getByRole('link', { name: 'Back to units' })).toBeInTheDocument();
  });
});
