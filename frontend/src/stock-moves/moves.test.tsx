import { MantineProvider } from '@mantine/core';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { useAuth } from 'react-oidc-context';
import { createMemoryRouter, RouterProvider } from 'react-router-dom';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { AppRoutes } from '../routes';
import type { StaffStockItem } from '../stock/staffTypes';
import { fakeAuth } from '../test/auth';
import { theme } from '../theme';
import type { StockMove, StockMoveDetail } from './types';

vi.mock('react-oidc-context', () => ({ useAuth: vi.fn(), hasAuthParams: () => false }));
// Mantine scrolls to the chosen option of a select, which jsdom does not implement.
Element.prototype.scrollIntoView ??= () => {};

const id = (n: number) => `0198c0de-0000-7000-8000-${String(n).padStart(12, '0')}`;
const WH = id(401);
const PRODUCT = id(501);
const FROM = id(601);
const TO = id(602);
const QUARANTINE = id(603);
const OFF = id(604);
const MOVE_ID = id(901);
const ACTOR = 'aaaaaaaa-0000-4000-8000-000000000001';
const MOVES = '/api/v1/stock-moves';
const ITEMS = '/api/v1/stock-items';
const UNITS = '/api/v1/ops/inventory-units';
const FORM = `/warehouse/stock-moves/new/${PRODUCT}/${FROM}`;

const ITEM: StaffStockItem = {
  stockItemId: 'si-1',
  productId: PRODUCT,
  sku: 'CABLE-1',
  sellerId: id(301),
  trackingMode: 'QUANTITY',
  warehouseId: WH,
  locationId: FROM,
  locationCode: 'A-01',
  onHand: 10,
  reserved: 3,
  available: 7,
};
const SERIALIZED: StaffStockItem = { ...ITEM, trackingMode: 'SERIALIZED', sku: 'PHONE-1' };

const location = (locationId: string, code: string, type = 'STORAGE', active = true) => ({
  id: locationId,
  code,
  type,
  active,
  warehouseId: WH,
});
const LOCATIONS = [
  location(FROM, 'A-01'),
  location(TO, 'B-02'),
  location(id(605), 'B-020'),
  location(QUARANTINE, 'Q-01', 'QUARANTINE'),
  location(OFF, 'Z-09', 'STORAGE', false),
];

const MOVE: StockMove = {
  moveId: MOVE_ID,
  productId: PRODUCT,
  sku: 'CABLE-1',
  sellerId: id(301),
  warehouseId: WH,
  fromLocationId: FROM,
  fromLocationCode: 'A-01',
  toLocationId: TO,
  toLocationCode: 'B-02',
  quantity: 4,
  movedByUserId: ACTOR,
  movedAt: '2026-12-02T10:00:00.000Z',
};
const DETAIL: StockMoveDetail = { ...MOVE, note: 'Emptying A-01', units: [] };

type Reply = { status?: number; body: unknown };
const paged = (content: unknown[]): Reply => ({
  body: {
    content,
    page: { number: 0, size: 20, totalElements: content.length, totalPages: 1 },
  },
});
const problem = (status: number, code: string, errors?: unknown[]): Reply => ({
  status,
  body: { status, code, title: code, errors },
});

interface Sent {
  key: string | null;
  body: Record<string, unknown>;
}

const calls: URL[] = [];
const posts: Sent[] = [];
let items: () => Reply;
let post: () => Reply | Promise<Reply>;
let moves: () => Reply;
let units: (search: URLSearchParams) => Reply;

function answer(url: URL): Reply {
  const path = url.pathname;
  if (path === ITEMS) return items();
  if (path === UNITS) return units(url.searchParams);
  if (path === MOVES) return moves();
  if (path === `${MOVES}/${MOVE_ID}`) return { body: DETAIL };
  if (path === '/api/v1/warehouses') return paged([{ id: WH, code: 'WH1', name: 'Main' }]);
  if (path === '/api/v1/locations') {
    const q = url.searchParams.get('q') ?? '';
    const type = url.searchParams.get('type');
    return paged(
      LOCATIONS.filter((l) => l.code.startsWith(q) && (!type || (l.type === type && l.active))),
    );
  }
  const product = { id: PRODUCT, sku: 'CABLE-1', name: 'Cable' };
  if (path === '/api/v1/products') return paged([product]);
  if (path === `/api/v1/products/${PRODUCT}`) return { body: product };
  return problem(404, 'RESOURCE_NOT_FOUND');
}

beforeEach(() => {
  calls.length = 0;
  posts.length = 0;
  items = () => paged([ITEM]);
  post = () => ({ status: 201, body: DETAIL });
  moves = () => paged([MOVE]);
  units = () => paged([]);
  vi.stubGlobal('fetch', async (request: Request) => {
    const url = new URL(request.url);
    calls.push(url);
    let reply: Reply;
    if (request.method === 'POST') {
      posts.push({
        key: request.headers.get('Idempotency-Key'),
        body: (await request.json()) as Record<string, unknown>,
      });
      reply = await post();
    } else {
      reply = answer(url);
    }
    return new Response(JSON.stringify(reply.body), {
      status: reply.status ?? 200,
      headers: { 'Content-Type': 'application/json' },
    });
  });
});

const last = (path: string) => calls.filter((c) => c.pathname === path).at(-1)?.searchParams;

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

const targetField = () => screen.findByRole('textbox', { name: 'Target location' });
const quantityField = () => screen.getByRole('textbox', { name: 'Quantity to move' });
const scanField = () => screen.findByRole('textbox', { name: 'Scan a unit barcode' });
const submit = () => userEvent.click(screen.getByRole('button', { name: 'Move stock' }));
/** As a hand scanner does: the text and Enter. */
const scan = async (field: HTMLElement, text: string) => userEvent.type(field, `${text}{Enter}`);
const chooseTarget = async () => {
  await scan(await targetField(), 'b-02');
  await screen.findByRole('button', { name: 'Change target' });
};

describe('moving a quantity', () => {
  it('shows what can be moved and why not all of it', async () => {
    open(FORM);
    const source = await screen.findByRole('group', { name: 'Source' });
    expect(within(source).getByRole('status')).toHaveTextContent(
      'On hand 10, reserved 3, available to move 7',
    );
    expect(source).toHaveTextContent('The 3 reserved for orders stay here');
    expect(last(ITEMS)?.get('productId')).toBe(PRODUCT);
    expect(last(ITEMS)?.get('locationId')).toBe(FROM);
    expect(last(ITEMS)?.get('includeEmpty')).toBe('true');
  });

  it('moves to a scanned location and opens the move', async () => {
    const router = open(FORM);
    await chooseTarget();
    expect(quantityField()).toHaveFocus();
    // Enter in the quantity field must not send the form
    await scan(quantityField(), '4');
    expect(posts).toHaveLength(0);
    await userEvent.type(screen.getByRole('textbox', { name: 'Note (optional)' }), 'Emptying');
    await submit();

    await waitFor(() => expect(router.state.location.pathname).toContain(MOVE_ID));
    expect(posts).toHaveLength(1);
    expect(posts[0]?.body).toEqual({
      productId: PRODUCT,
      fromLocationId: FROM,
      toLocationId: TO,
      quantity: 4,
      note: 'Emptying',
    });
    expect(posts[0]?.key).toBeTruthy();
    expect(await screen.findByText('Emptying A-01')).toBeInTheDocument();
  });

  it('offers only other active storage locations and takes only a whole code', async () => {
    open(FORM);
    const field = await targetField();
    const offered = await screen.findByRole('group', { name: 'Storage locations' });
    await within(offered).findByRole('button', { name: 'B-02' });
    expect(
      within(offered)
        .getAllByRole('button')
        .map((b) => b.textContent),
    ).toEqual(['B-02', 'B-020']);

    for (const [code, message] of [
      ['A-01', 'A-01 is where the stock is now'],
      ['Q-01', 'Q-01 is a quarantine location'],
      ['Z-09', 'Z-09 is deactivated'],
      ['B-0', 'There is no location B-0 in this warehouse'],
    ] as const) {
      await scan(field, code);
      expect(await screen.findByText(new RegExp(message))).toBeInTheDocument();
      // the next scan starts from an empty field
      expect(field).toHaveValue('');
    }
    expect(posts).toHaveLength(0);

    await userEvent.click(within(offered).getByRole('button', { name: 'B-020' }));
    expect(screen.getByText('B-020')).toBeInTheDocument();
    await userEvent.click(screen.getByRole('button', { name: 'Change target' }));
    expect(await targetField()).toHaveValue('');
  });

  it('does not send more than is available, and fills in all of it', async () => {
    open(FORM);
    await chooseTarget();
    await userEvent.type(quantityField(), '8');
    await submit();
    expect(
      await screen.findByText('Only 7 can be moved: 3 are reserved for orders'),
    ).toBeInTheDocument();
    expect(posts).toHaveLength(0);
    await userEvent.click(screen.getByRole('button', { name: 'All available (7)' }));
    expect(quantityField()).toHaveValue('7');
  });

  it.each([
    ['RESERVED_STOCK_PROTECTED', /Reserved stock cannot be moved/],
    ['NEGATIVE_STOCK_NOT_ALLOWED', /no longer holds that many/],
  ])('explains %s and shows what the location holds now', async (code, message) => {
    open(FORM);
    await chooseTarget();
    await userEvent.type(quantityField(), '6');
    items = () => paged([{ ...ITEM, onHand: 5, reserved: 3, available: 2 }]);
    post = () => problem(422, code);
    await submit();

    expect(await screen.findByText(message)).toBeInTheDocument();
    await waitFor(() =>
      expect(screen.getByRole('group', { name: 'Source' })).toHaveTextContent(
        'On hand 5, reserved 3, available to move 2',
      ),
    );
    // the entries stay, are checked against the new numbers, and a new submit is a new request
    expect(quantityField()).toHaveValue('6');
    await submit();
    expect(await screen.findByText('Only 5 are at this location')).toBeInTheDocument();
    expect(posts).toHaveLength(1);
    post = () => ({ status: 201, body: DETAIL });
    await userEvent.clear(quantityField());
    await userEvent.type(quantityField(), '2');
    await submit();
    await waitFor(() => expect(posts).toHaveLength(2));
    expect(posts[1]?.key).not.toBe(posts[0]?.key);
  });

  it('drops an unusable target and asks for another', async () => {
    open(FORM);
    await chooseTarget();
    await userEvent.type(quantityField(), '1');
    post = () => problem(422, 'INVALID_LOCATION');
    await submit();
    expect(await screen.findByText(/must be an active storage location/)).toBeInTheDocument();
    expect(await targetField()).toBeInTheDocument();
  });

  it('sends a lost move again with the same key', async () => {
    const router = open(FORM);
    await chooseTarget();
    await userEvent.type(quantityField(), '4');
    post = () => Promise.reject(new TypeError('offline'));
    await submit();

    expect(
      await screen.findByText('We could not confirm that the stock was moved'),
    ).toBeInTheDocument();
    expect(quantityField()).toBeDisabled();
    expect(screen.queryByRole('button', { name: 'Move stock' })).not.toBeInTheDocument();

    post = () => problem(409, 'IDEMPOTENCY_KEY_IN_PROGRESS');
    await userEvent.click(screen.getByRole('button', { name: 'Send again' }));
    expect(await screen.findByText(/still being processed/)).toBeInTheDocument();

    post = () => ({ status: 201, body: DETAIL });
    await userEvent.click(screen.getByRole('button', { name: 'Send again' }));
    await waitFor(() => expect(router.state.location.pathname).toContain(MOVE_ID));
    expect(posts).toHaveLength(3);
    expect(new Set(posts.map((p) => p.key)).size).toBe(1);
    expect(posts[2]?.body).toEqual(posts[0]?.body);
  });

  it('asks before entries are lost', async () => {
    const router = open(FORM);
    await chooseTarget();
    await userEvent.click(screen.getByRole('link', { name: 'Choose another source' }));
    expect(await screen.findByText(/on this move are not saved/)).toBeInTheDocument();
    await userEvent.click(screen.getByRole('button', { name: 'Keep editing' }));
    expect(router.state.location.pathname).toBe(FORM);
  });

  it('says so when everything is reserved or the location holds none', async () => {
    items = () => paged([{ ...ITEM, onHand: 3, available: 0 }]);
    open(FORM);
    expect(await screen.findByText('Everything here is reserved for orders.')).toBeInTheDocument();
  });

  it.each([
    ['nothing there', () => paged([]), 'Nothing to move'],
    ['a failed read', () => problem(503, 'SERVICE_UNAVAILABLE'), 'Something went wrong'],
  ])('shows %s', async (_, reply, title) => {
    items = reply;
    open(FORM);
    expect(await screen.findByText(title)).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Move stock' })).not.toBeInTheDocument();
  });
});

describe('moving serialized units', () => {
  beforeEach(() => {
    items = () => paged([SERIALIZED]);
  });

  const row = (barcode: string) => screen.getByRole('group', { name: `Unit ${barcode}` });

  it('takes each scanned barcode once and marks the refused one at its row', async () => {
    open(FORM);
    await chooseTarget();
    const field = await scanField();
    await scan(field, 'IU1');
    await scan(field, 'IU2');
    await scan(field, 'IU1');
    expect(screen.getByRole('alert')).toHaveTextContent('IU1 is already in the list.');
    expect(screen.getByText('2 of at most 100 units to move')).toBeInTheDocument();
    // a scanner's Enter does not send the move
    expect(posts).toHaveLength(0);

    post = () =>
      problem(422, 'UNKNOWN_UNIT_BARCODE', [
        { field: 'unitBarcodes[1]', code: 'UNKNOWN_UNIT_BARCODE', message: 'x' },
      ]);
    await submit();
    expect(await screen.findByText(/remove the marked barcodes/)).toBeInTheDocument();
    expect(row('IU2')).toHaveAttribute('aria-invalid', 'true');
    expect(row('IU1')).not.toHaveAttribute('aria-invalid');
    expect(posts[0]?.body).toMatchObject({ unitBarcodes: ['IU1', 'IU2'] });
    expect(posts[0]?.body).not.toHaveProperty('quantity');

    // the mark stays with its barcode when another row goes
    await userEvent.click(screen.getByRole('button', { name: 'Remove IU1' }));
    expect(row('IU2')).toHaveAttribute('aria-invalid', 'true');
    await userEvent.click(screen.getByRole('button', { name: 'Remove IU2' }));
    expect(screen.getByText('0 of at most 100 units to move')).toBeInTheDocument();
  });

  it('marks the units that are reserved', async () => {
    units = (search) =>
      search.get('status') === 'RESERVED' ? paged([{ barcode: 'IU2' }]) : paged([]);
    open(FORM);
    await chooseTarget();
    await scan(await scanField(), 'IU1');
    await scan(await scanField(), 'IU2');
    post = () => problem(422, 'RESERVED_STOCK_PROTECTED');
    await submit();
    expect(
      await screen.findByText('Reserved for an order: it cannot be moved'),
    ).toBeInTheDocument();
    expect(row('IU2')).toHaveAttribute('aria-invalid', 'true');
    expect(row('IU1')).not.toHaveAttribute('aria-invalid');
    expect(last(UNITS)?.get('locationId')).toBe(FROM);
  });

  it('holds at most 100 units', async () => {
    open(FORM);
    const field = await scanField();
    for (let i = 1; i <= 101; i++) {
      fireEvent.change(field, { target: { value: `IU${i}` } });
      fireEvent.keyDown(field, { key: 'Enter' });
    }
    expect(screen.getByText('100 of at most 100 units to move')).toBeInTheDocument();
    expect(screen.getByRole('alert')).toHaveTextContent('IU101 was not added');
  }, 30_000);

  it('sends a scan to the right field when a button has the focus', async () => {
    open(FORM);
    await chooseTarget();
    const field = await scanField();
    screen.getByRole('button', { name: 'Move stock' }).focus();
    await userEvent.keyboard('IU7{Enter}');
    expect(row('IU7')).toBeInTheDocument();
    expect(field).toHaveValue('');
    expect(posts).toHaveLength(0);
  });
});

describe('the ways in', () => {
  it('leads from a stock item to the form, only if something is free', async () => {
    items = () =>
      paged([ITEM, { ...ITEM, stockItemId: 'si-2', locationCode: 'C-03', available: 0 }]);
    open('/warehouse/stock');
    const link = await screen.findByRole('link', { name: 'Move CABLE-1 from A-01' });
    expect(link).toHaveAttribute('href', FORM);
    expect(screen.queryByRole('link', { name: 'Move CABLE-1 from C-03' })).not.toBeInTheDocument();
  });

  it('leads from the menu over the product to the source', async () => {
    const router = open('/warehouse/stock-moves/new', ['ADMIN']);
    await userEvent.click(await screen.findByRole('combobox', { name: 'Product' }));
    await userEvent.click(
      await screen.findByText('CABLE-1 · Cable', { selector: '[role="option"] *' }),
    );
    const sources = await screen.findByRole('group', { name: 'Source locations' });
    expect(sources).toHaveTextContent('7 of 10 can be moved, 3 reserved for orders');
    await userEvent.click(within(sources).getByRole('link', { name: 'A-01 (WH1)' }));
    expect(router.state.location.pathname).toBe(FORM);
  });

  it('says when no location holds the product', async () => {
    items = () => paged([]);
    open(`/warehouse/stock-moves/new?productId=${PRODUCT}`, ['WAREHOUSE_MANAGER']);
    expect(await screen.findByText('No stock of this product')).toBeInTheDocument();
  });

  it('is closed to sellers', async () => {
    open('/warehouse/stock-moves', ['SELLER']);
    expect(await screen.findByText('Access denied')).toBeInTheDocument();
    expect(calls.some((c) => c.pathname === MOVES)).toBe(false);
  });
});

describe('history of moves', () => {
  it('lists the moves, newest first, with the filters of the address', async () => {
    open(
      `/warehouse/stock-moves?warehouseId=${WH}&locationId=${TO}&productId=${PRODUCT}&createdFrom=2026-12-01&createdTo=2026-12-02`,
    );
    const table = await screen.findByRole('region', { name: 'Stock moves' });
    const link = await within(table).findByRole('link', { name: /View move of CABLE-1/ });
    expect(link).toHaveAttribute('href', `/warehouse/stock-moves/${MOVE_ID}`);
    expect(within(table).getByText('B-02')).toBeInTheDocument();
    expect(within(table).getByText('User aaaaaaaa')).toBeInTheDocument();
    const sent = last(MOVES);
    expect(sent?.get('sort')).toBe('createdAt,desc');
    expect(sent?.get('warehouseId')).toBe(WH);
    expect(sent?.get('locationId')).toBe(TO);
    expect(sent?.get('productId')).toBe(PRODUCT);
    expect(sent?.get('createdFrom')).toBe(new Date(2026, 11, 1).toISOString());
    expect(sent?.get('createdTo')).toBe(new Date(2026, 11, 3).toISOString());
  });

  it('clears filters that match nothing', async () => {
    moves = () => paged([]);
    open(`/warehouse/stock-moves?productId=${PRODUCT}`);
    expect(await screen.findByText('No move matches the filters')).toBeInTheDocument();
    await userEvent.click(screen.getByRole('button', { name: 'Clear filters' }));
    expect(await screen.findByText('No stock has been moved yet')).toBeInTheDocument();
    expect(last(MOVES)?.has('productId')).toBe(false);
  });

  it('shows a failed list with a retry', async () => {
    moves = () => problem(503, 'SERVICE_UNAVAILABLE');
    open('/warehouse/stock-moves');
    expect(await screen.findByText(/temporarily unavailable/)).toBeInTheDocument();
  });

  it('shows one move with its note and units', async () => {
    open(`/warehouse/stock-moves/${MOVE_ID}`);
    expect(await screen.findByText('Emptying A-01')).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Move more from A-01' })).toHaveAttribute('href', FORM);
  });

  it.each([`/warehouse/stock-moves/${id(999)}`, '/warehouse/stock-moves/nonsense'])(
    'explains an unknown move (%s)',
    async (path) => {
      open(path);
      expect(await screen.findByRole('alert')).toHaveTextContent(/could not find|not valid/);
    },
  );
});
