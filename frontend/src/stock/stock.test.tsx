import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { useAuth } from 'react-oidc-context';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { AppRoutes } from '../routes';
import { fakeAuth } from '../test/auth';
import { renderWithProviders } from '../test/render';
import type { StockSummary, Unit, UnitDetail } from './types';

vi.mock('react-oidc-context', () => ({ useAuth: vi.fn(), hasAuthParams: () => false }));

const MUG: StockSummary = {
  productId: '0198c0de-0000-7000-8000-000000000001',
  sku: 'MUG-1',
  name: 'Coffee Mug',
  trackingMode: 'QUANTITY',
  active: false,
  onHand: 1200,
  reserved: 3,
  available: 1197,
  quarantined: 4,
  threshold: 2000,
  lowStock: true,
};
const PHONE: StockSummary = {
  productId: '0198c0de-0000-7000-8000-000000000002',
  sku: 'PHONE-1',
  name: 'Phone',
  trackingMode: 'SERIALIZED',
  active: true,
  onHand: 2,
  reserved: 1,
  available: 1,
  quarantined: 0,
  lowStock: false,
};
const UNIT: Unit = {
  unitId: '0198c0de-0000-7000-8000-000000000011',
  barcode: 'IU0000012345',
  manufacturerSerial: 'SN-77',
  productId: PHONE.productId,
  sku: 'PHONE-1',
  status: 'RESERVED',
  updatedAt: '2026-12-02T10:00:00.000Z',
};
/** The product details are not known to inventory yet, and there is no serial. */
const BARE: Unit = {
  unitId: '0198c0de-0000-7000-8000-000000000012',
  barcode: 'IU0000012346',
  productId: PHONE.productId,
  status: 'QUARANTINED',
  updatedAt: '2026-12-03T10:00:00.000Z',
};
const DETAIL: UnitDetail = {
  ...UNIT,
  history: [
    { toStatus: 'AVAILABLE', cause: 'PUT_AWAY', occurredAt: '2026-12-01T10:00:00.000Z' },
    {
      fromStatus: 'AVAILABLE',
      toStatus: 'RESERVED',
      cause: 'RESERVED',
      occurredAt: '2026-12-02T10:00:00.000Z',
    },
  ],
};

interface Call {
  path: string;
  search: URLSearchParams;
  headers: Headers;
}
type Reply = { status?: number; body?: unknown };

const calls: Call[] = [];
let respond: (call: Call) => Reply;

const page = (content: unknown[], total = content.length): Reply => ({
  body: {
    content,
    page: { number: 0, size: 20, totalElements: total, totalPages: Math.ceil(total / 20) },
  },
});
const problem = (status: number, code: string): Reply => ({
  status,
  body: { status, code, title: code, correlationId: 'c-1' },
});
const last = (path: string) => calls.filter((c) => c.path === path).at(-1)?.search;
const STOCK = '/api/v1/stock-summaries';
const UNITS = '/api/v1/inventory-units';

function open(path: string, roles: string[] = ['SELLER']) {
  vi.mocked(useAuth).mockReturnValue(fakeAuth({ roles }));
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  renderWithProviders(
    <QueryClientProvider client={client}>
      <AppRoutes />
    </QueryClientProvider>,
    [path],
  );
}

/** jsdom never finishes the dropdown transition, so its options count as hidden: find them by text. */
const pickOption = async (label: string) =>
  userEvent.click(await screen.findByText(label, { selector: '[role="option"] *' }));

beforeEach(() => {
  calls.length = 0;
  respond = (call) => {
    if (call.path === STOCK) return page([MUG, PHONE]);
    if (call.path === UNITS) return page([UNIT, BARE]);
    if (call.path.startsWith(`${STOCK}/`))
      return { body: call.path.endsWith(MUG.productId) ? MUG : PHONE };
    return { body: DETAIL };
  };
  vi.stubGlobal('fetch', async (request: Request) => {
    const url = new URL(request.url);
    const call = { path: url.pathname, search: url.searchParams, headers: request.headers };
    calls.push(call);
    const reply = respond(call);
    return new Response(JSON.stringify(reply.body), {
      status: reply.status ?? 200,
      headers: { 'Content-Type': 'application/json' },
    });
  });
});

describe('stock totals (UC-INVENTORY-001)', () => {
  it('shows the totals per product, explains them and marks low stock and inactive', async () => {
    open('/seller/stock');
    const mug = (await screen.findByText('Coffee Mug')).closest('tr') as HTMLElement;
    for (const text of ['1,200', '3', '1,197', '4', 'Inactive', 'Threshold: 2,000']) {
      expect(within(mug).getByText(text)).toBeInTheDocument();
    }
    expect(within(mug).getByText('Low stock')).toBeInTheDocument();
    expect(within(mug).queryByRole('link', { name: /View units/ })).not.toBeInTheDocument();
    const phone = screen.getByText('Phone').closest('tr') as HTMLElement;
    expect(within(phone).getByText('No threshold')).toBeInTheDocument();
    expect(within(phone).queryByText('Inactive')).not.toBeInTheDocument();
    expect(screen.getByText(/on hand minus reserved/)).toBeInTheDocument();
    expect(screen.queryByText(/location/i)).not.toBeInTheDocument();
    expect(last(STOCK)?.getAll('sort')).toEqual(['createdAt,desc']);
    expect(last(STOCK)?.has('lowStock')).toBe(false);
    expect(calls[0]?.headers.get('Authorization')).toMatch(/^Bearer /);
    // the screen is reachable from the navigation
    expect(screen.getByRole('link', { name: 'Stock' })).toHaveAttribute('href', '/seller/stock');
  });

  it('filters by low stock and text, and clears the filters', async () => {
    respond = (call) => page(call.search.has('q') ? [] : [MUG]);
    open('/seller/stock');
    await screen.findByText('Coffee Mug');

    await userEvent.click(screen.getByRole('switch', { name: 'Low stock only' }));
    await waitFor(() => expect(last(STOCK)?.get('lowStock')).toBe('true'));

    await userEvent.type(screen.getByLabelText('Search'), 'tea{Enter}');
    expect(await screen.findByText('No products match the filters')).toBeInTheDocument();
    expect(last(STOCK)?.get('q')).toBe('tea');

    await userEvent.click(screen.getByRole('button', { name: 'Clear filters' }));
    expect(await screen.findByText('Coffee Mug')).toBeInTheDocument();
    expect(screen.getByRole('switch', { name: 'Low stock only' })).not.toBeChecked();
    expect(last(STOCK)?.has('q')).toBe(false);
  });

  it('sorts by available', async () => {
    open('/seller/stock');
    await screen.findByText('Coffee Mug');
    await userEvent.click(screen.getByText('Available', { selector: 'th *' }));
    await waitFor(() => expect(last(STOCK)?.getAll('sort')).toEqual(['available,desc']));
  });

  it('invites a seller without products to create one', async () => {
    respond = () => page([]);
    open('/seller/stock');
    expect(await screen.findByText('No products yet')).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Create product' })).toHaveAttribute(
      'href',
      '/seller/products/new',
    );
  });

  it('shows a friendly error with a retry', async () => {
    respond = () => problem(503, 'SERVICE_UNAVAILABLE');
    open('/seller/stock');
    expect(await screen.findByRole('alert')).toHaveTextContent('temporarily unavailable');
    respond = () => page([MUG]);
    await userEvent.click(screen.getByRole('button', { name: 'Try again' }));
    expect(await screen.findByText('Coffee Mug')).toBeInTheDocument();
  });

  it('is not reachable for warehouse staff', async () => {
    open('/seller/stock', ['WAREHOUSE_WORKER']);
    expect(await screen.findByText(/permission|access/i)).toBeInTheDocument();
    expect(calls.filter((c) => c.path === STOCK)).toHaveLength(0);
  });
});

describe('serialized units (UC-INVENTORY-002)', () => {
  it('lists units, also one without SKU and serial', async () => {
    open('/seller/stock');
    await userEvent.click(await screen.findByRole('link', { name: 'Serialized units' }));
    const bare = (await screen.findByRole('link', { name: BARE.barcode })).closest(
      'tr',
    ) as HTMLElement;
    expect(within(bare).getByText('Not known yet')).toBeInTheDocument();
    expect(within(bare).getByText('In quarantine')).toBeInTheDocument();
    expect(within(bare).getByText('-')).toBeInTheDocument();
    expect(screen.getByText('SN-77')).toBeInTheDocument();
    expect(last(UNITS)?.getAll('sort')).toEqual(['createdAt,desc']);
    expect(last(UNITS)?.has('productId')).toBe(false);
  });

  it('pages on the server and filters by status and barcode', async () => {
    respond = (call) => page(call.search.has('barcode') ? [] : [UNIT], 5000);
    open('/seller/stock/units?page=3');
    await screen.findByRole('link', { name: UNIT.barcode });
    expect(last(UNITS)?.get('page')).toBe('2');
    expect(last(UNITS)?.get('size')).toBe('20');

    await userEvent.click(screen.getByRole('combobox', { name: 'Status' }));
    await pickOption('Shipped');
    await waitFor(() => expect(last(UNITS)?.getAll('status')).toEqual(['SHIPPED']));
    expect(last(UNITS)?.get('page')).toBe('0');

    respond = (call) => page(call.search.has('barcode') ? [] : [UNIT]);
    const barcode = screen.getByLabelText('Barcode');
    await userEvent.type(barcode, 'x'.repeat(21) + '{Enter}');
    expect(screen.getByText('A barcode has at most 20 characters')).toBeInTheDocument();
    expect(last(UNITS)?.has('barcode')).toBe(false);

    await userEvent.clear(barcode);
    await userEvent.type(barcode, ' IU9 {Enter}');
    expect(await screen.findByText('No units match the filters')).toBeInTheDocument();
    expect(last(UNITS)?.get('barcode')).toBe('IU9');
    await userEvent.click(screen.getByRole('button', { name: 'Clear filters' }));
    expect(await screen.findByRole('link', { name: UNIT.barcode })).toBeInTheDocument();
    expect(last(UNITS)?.has('status')).toBe(false);
  });

  it('limits the list to the product chosen in the stock table', async () => {
    open('/seller/stock');
    await userEvent.click(await screen.findByRole('link', { name: 'View units of PHONE-1' }));
    expect(await screen.findByText('Units of PHONE-1 · Phone')).toBeInTheDocument();
    expect(last(UNITS)?.get('productId')).toBe(PHONE.productId);

    await userEvent.click(screen.getByRole('button', { name: 'Show all products' }));
    await waitFor(() => expect(last(UNITS)?.has('productId')).toBe(false));
    expect(screen.queryByText('Units of PHONE-1 · Phone')).not.toBeInTheDocument();
  });

  it('explains why a quantity-tracked product has no units', async () => {
    respond = (call) => (call.path === UNITS ? page([]) : { body: MUG });
    open(`/seller/stock/units?productId=${MUG.productId}`);
    expect(await screen.findByText(/tracked by quantity/)).toBeInTheDocument();
    expect(screen.getByText('Units of MUG-1 · Coffee Mug (inactive product)')).toBeInTheDocument();
    expect(screen.getByText('No units for this product')).toBeInTheDocument();
  });

  it('says so when the product is unknown or belongs to someone else', async () => {
    respond = (call) => (call.path === UNITS ? page([]) : problem(404, 'RESOURCE_NOT_FOUND'));
    open(`/seller/stock/units?productId=${MUG.productId}`);
    expect(await screen.findByRole('alert')).toHaveTextContent('could not find');
  });

  it('shows an empty state without any units', async () => {
    respond = () => page([]);
    open('/seller/stock/units');
    expect(await screen.findByText('No serialized units yet')).toBeInTheDocument();
  });

  it('shows the history of a unit and returns to the same filters', async () => {
    open('/seller/stock/units?status=RESERVED');
    await userEvent.click(await screen.findByRole('link', { name: UNIT.barcode }));
    const history = await screen.findByRole('table', { name: 'History' });
    const rows = within(history).getAllByRole('row').slice(1);
    expect(rows).toHaveLength(2);
    expect(rows[0]).toHaveTextContent('Stored in the warehouse-Available');
    expect(rows[1]).toHaveTextContent('Reserved for an orderAvailableReserved');
    expect(screen.getByRole('link', { name: 'PHONE-1' })).toHaveAttribute(
      'href',
      `/seller/products/${PHONE.productId}`,
    );
    expect(screen.getByRole('link', { name: 'Back to units' })).toHaveAttribute(
      'href',
      '/seller/stock/units?status=RESERVED',
    );
  });

  it('opens a unit from its row', async () => {
    open('/seller/stock/units');
    await userEvent.click(await screen.findByText('SN-77'));
    expect(await screen.findByRole('table', { name: 'History' })).toBeInTheDocument();
  });

  it('shows not found for a foreign unit, with a way back', async () => {
    respond = () => problem(404, 'RESOURCE_NOT_FOUND');
    open(`/seller/stock/units/${UNIT.unitId}`);
    expect(await screen.findByRole('alert')).toHaveTextContent('could not find');
    expect(screen.getByRole('link', { name: 'Back to units' })).toHaveAttribute(
      'href',
      '/seller/stock/units',
    );
  });
});
