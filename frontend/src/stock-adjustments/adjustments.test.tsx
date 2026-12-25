import { MantineProvider } from '@mantine/core';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { render, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { useAuth } from 'react-oidc-context';
import { createMemoryRouter, RouterProvider } from 'react-router-dom';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { AppRoutes } from '../routes';
import { BarcodeList } from '../stock-moves/BarcodeList';
import type { StaffStockItem } from '../stock/staffTypes';
import { fakeAuth } from '../test/auth';
import { theme } from '../theme';
import type { Adjustment, AdjustmentDetail } from './types';

vi.mock('react-oidc-context', () => ({ useAuth: vi.fn(), hasAuthParams: () => false }));
// Mantine scrolls to the chosen option of a select, which jsdom does not implement.
Element.prototype.scrollIntoView ??= () => {};

const id = (n: number) => `0198c0de-0000-7000-8000-${String(n).padStart(12, '0')}`;
const WH = id(401);
const OTHER_WH = id(402);
const PRODUCT = id(501);
const SELLER = id(301);
const AT = id(601);
const ELSEWHERE = id(602);
const QUARANTINE = id(603);
const ADJUSTMENT = id(901);
const LOT = id(902);
const PHOTO = id(903);
const ACTOR = 'aaaaaaaa-0000-4000-8000-000000000001';

const BASE = '/warehouse/manager/stock-adjustments';
const API = '/api/v1/stock-adjustments';
const ITEMS = '/api/v1/stock-items';
const UNITS = '/api/v1/ops/inventory-units';
const FORM = `${BASE}/new/${PRODUCT}/${AT}`;

const ITEM: StaffStockItem = {
  stockItemId: 'si-1',
  productId: PRODUCT,
  sku: 'CABLE-1',
  sellerId: SELLER,
  trackingMode: 'QUANTITY',
  warehouseId: WH,
  locationId: AT,
  locationCode: 'A-01',
  onHand: 10,
  reserved: 3,
  available: 7,
};

const location = (locationId: string, code: string, type = 'STORAGE', warehouseId = WH) => ({
  id: locationId,
  code,
  type,
  active: true,
  warehouseId,
});
const LOCATIONS = [
  location(AT, 'A-01'),
  location(ELSEWHERE, 'B-02'),
  location(QUARANTINE, 'Q-01', 'QUARANTINE'),
];

const ROW: Adjustment = {
  adjustmentId: ADJUSTMENT,
  productId: PRODUCT,
  sku: 'CABLE-1',
  sellerId: SELLER,
  warehouseId: WH,
  locationId: AT,
  locationCode: 'A-01',
  quantityDelta: -2,
  reasonCode: 'DAMAGED',
  damageReasonCode: 'DEFECTIVE',
  quarantineLotId: LOT,
  adjustedByUserId: ACTOR,
  adjustedAt: '2026-12-02T10:00:00.000Z',
};
const DETAIL: AdjustmentDetail = {
  ...ROW,
  note: 'Fell off the shelf',
  sellerNote: 'Two cables are torn',
  quarantineLocationId: QUARANTINE,
  attachmentIds: [],
  units: [],
};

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
let detail: AdjustmentDetail;
let units: (search: URLSearchParams) => Reply;
let trackingMode: 'QUANTITY' | 'SERIALIZED';

function answer(url: URL): Reply {
  const path = url.pathname;
  if (path === ITEMS) return items();
  if (path === UNITS) return units(url.searchParams);
  if (path === API) return paged([ROW]);
  if (path === `${API}/${ADJUSTMENT}`) return { body: detail };
  if (path === `/api/v1/ops/quarantine-lots/${LOT}`) {
    return { body: { lotId: LOT, lotNumber: 'QL-00000007', status: 'AWAITING_DECISION' } };
  }
  if (path === '/api/v1/warehouses') {
    return paged([
      { id: WH, code: 'WH1', name: 'Main' },
      { id: OTHER_WH, code: 'WH2', name: 'Other' },
    ]);
  }
  if (path === '/api/v1/locations') {
    const q = url.searchParams.get('q') ?? '';
    const type = url.searchParams.get('type');
    return paged(LOCATIONS.filter((l) => l.code.startsWith(q) && (!type || l.type === type)));
  }
  const found = LOCATIONS.find((l) => path === `/api/v1/locations/${l.id}`);
  if (found) return { body: found };
  const product = { id: PRODUCT, sku: 'CABLE-1', name: 'Cable', sellerId: SELLER, trackingMode };
  if (path === '/api/v1/products') return paged([product]);
  if (path === `/api/v1/products/${PRODUCT}`) return { body: product };
  return problem(404, 'RESOURCE_NOT_FOUND');
}

beforeEach(() => {
  calls.length = 0;
  posts.length = 0;
  trackingMode = 'QUANTITY';
  items = () => paged([ITEM]);
  post = () => ({ status: 201, body: DETAIL });
  detail = DETAIL;
  units = () => paged([]);
  URL.createObjectURL = () => 'blob:photo';
  URL.revokeObjectURL = () => {};
  // Vitest cannot turn a jsdom file into a request body
  vi.spyOn(FormData.prototype, 'append').mockImplementation(() => {});
  vi.stubGlobal('fetch', async (request: Request) => {
    const url = new URL(request.url);
    calls.push(url);
    let reply: Reply;
    if (url.pathname === '/api/v1/attachments') {
      reply = { status: 201, body: { id: PHOTO, fileName: 'torn.jpg' } };
    } else if (request.method === 'POST') {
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

function open(path: string, roles: string[] = ['WAREHOUSE_MANAGER']) {
  vi.mocked(useAuth).mockReturnValue(fakeAuth({ roles, claims: { warehouse_ids: [WH] } }));
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  const router = createMemoryRouter([{ path: '*', element: <AppRoutes /> }], {
    initialEntries: [path],
  });
  render(
    <MantineProvider theme={theme} env="test">
      <QueryClientProvider client={client}>
        <RouterProvider router={router} />
      </QueryClientProvider>
    </MantineProvider>,
  );
  return router;
}

const reason = async (name: string) =>
  userEvent.click(await screen.findByRole('radio', { name: new RegExp(`^${name}`) }));
const text = (name: RegExp) => screen.getByRole('textbox', { name });
const staffNote = () => userEvent.type(text(/^Staff note/), 'Counted twice');
const review = () => userEvent.click(screen.getByRole('button', { name: 'Review adjustment' }));
const confirm = async (name: string) =>
  userEvent.click(await screen.findByRole('button', { name }));
const result = () => screen.getByRole('group', { name: 'Result' });

describe('who may do what', () => {
  it('lets a manager adjust from the history and the stock screen', async () => {
    open(BASE);
    expect(await screen.findByRole('link', { name: 'Adjust stock' })).toBeInTheDocument();
    expect(screen.getByRole('navigation')).toHaveTextContent('Stock adjustments');
  });

  it('lets an admin read, but not adjust', async () => {
    open(BASE, ['ADMIN']);
    expect(await screen.findByText('−2 removed')).toBeInTheDocument();
    expect(screen.queryByRole('link', { name: 'Adjust stock' })).not.toBeInTheDocument();
  });

  it('refuses the form to an admin', async () => {
    open(FORM, ['ADMIN']);
    expect(await screen.findByText('Access denied')).toBeInTheDocument();
  });

  it('shows a worker neither the navigation entry nor the screens', async () => {
    open(BASE, ['WAREHOUSE_WORKER']);
    expect(await screen.findByText('Access denied')).toBeInTheDocument();
    expect(screen.getByRole('navigation')).not.toHaveTextContent('Stock adjustments');
  });

  it.each([
    ['WAREHOUSE_MANAGER', true],
    ['ADMIN', false],
    ['WAREHOUSE_WORKER', false],
  ])('offers Adjust on the stock screen to %s: %s', async (role, offered) => {
    open('/warehouse/stock', [role]);
    await screen.findByText('A-01');
    expect(screen.queryByRole('link', { name: 'Adjust CABLE-1 at A-01' }) !== null).toBe(offered);
  });
});

describe('adjusting a quantity', () => {
  it('shows the result, asks to confirm and sends a signed count correction', async () => {
    const router = open(FORM);
    await reason('Count correction');
    await userEvent.type(text(/^Difference/), '2');
    // nothing is assumed about the direction
    expect(screen.queryByRole('group', { name: 'Result' })).not.toBeInTheDocument();
    await review();
    expect(await screen.findByText('Choose whether stock is added or removed')).toBeInTheDocument();
    expect(screen.getByText('Enter a note for the staff')).toBeInTheDocument();
    await userEvent.click(screen.getByRole('radio', { name: /Remove/ }));
    expect(result()).toHaveTextContent('Stock goes DOWN: −2 removed');
    expect(within(result()).getByRole('row', { name: /On hand 10 8/ })).toBeInTheDocument();
    expect(within(result()).getByRole('row', { name: /Available 7 5/ })).toBeInTheDocument();
    await staffNote();
    await review();
    const dialog = await screen.findByRole('dialog', { name: 'Change the stock?' });
    expect(dialog).toHaveTextContent('No note for the seller.');
    expect(posts).toHaveLength(0);
    await confirm('Remove 2 units from stock');

    await waitFor(() => expect(router.state.location.pathname).toBe(`${BASE}/${ADJUSTMENT}`));
    expect(posts).toHaveLength(1);
    expect(posts[0]?.body).toEqual({
      productId: PRODUCT,
      locationId: AT,
      reasonCode: 'COUNT_CORRECTION',
      quantityDelta: -2,
      note: 'Counted twice',
    });
    expect(posts[0]?.key).toBeTruthy();
  });

  it('adds found stock and tells which text the seller sees', async () => {
    open(FORM);
    await reason('Found');
    await userEvent.type(text(/^Quantity to add/), '3');
    expect(result()).toHaveTextContent('Stock goes UP: +3 added');
    expect(screen.getByText('Required. For staff only, the seller never sees it.')).toBeVisible();
    expect(screen.getByText(/Optional\. The seller sees this text/)).toBeVisible();
    await staffNote();
    await userEvent.type(text(/^Note to the seller/), 'Found behind the rack');
    await review();
    expect(await screen.findByRole('dialog')).toHaveTextContent(
      'The seller sees: Found behind the rack',
    );
    await confirm('Add 3 units to stock');
    await waitFor(() => expect(posts).toHaveLength(1));
    expect(posts[0]?.body).toMatchObject({
      reasonCode: 'FOUND',
      quantityDelta: 3,
      sellerNote: 'Found behind the rack',
    });
  });

  it('never removes reserved stock', async () => {
    open(FORM);
    await reason('Lost');
    await userEvent.type(text(/^Quantity to remove/), '8');
    await staffNote();
    await review();
    expect(
      await screen.findByText('Only 7 can be removed: 3 are reserved for orders'),
    ).toBeInTheDocument();
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
  });

  it('warns when the stock changed before the confirmation', async () => {
    open(FORM);
    await reason('Lost');
    await userEvent.type(text(/^Quantity to remove/), '5');
    await staffNote();
    items = () => paged([{ ...ITEM, onHand: 6, available: 3 }]);
    await review();
    const dialog = await screen.findByRole('dialog');
    expect(await within(dialog).findByText('The stock changed in the meantime')).toBeVisible();
    expect(dialog).toHaveTextContent('Only 3 can be removed');
    expect(
      within(dialog).getByRole('button', { name: 'Remove 5 units from stock' }),
    ).toBeDisabled();
  });

  it('adds found units where no stock item exists yet', async () => {
    items = () => paged([]);
    open(FORM);
    await reason('Found');
    await userEvent.type(text(/^Quantity to add/), '1');
    expect(within(result()).getByRole('row', { name: /On hand 0 1/ })).toBeInTheDocument();
  });

  it('sends a lost answer again with the same key and body', async () => {
    post = () => Promise.reject(new TypeError('offline'));
    const router = open(FORM);
    await reason('Lost');
    await userEvent.type(text(/^Quantity to remove/), '1');
    await staffNote();
    await review();
    await confirm('Remove 1 unit from stock');
    expect(
      await screen.findByText('We could not confirm that the stock was changed'),
    ).toBeInTheDocument();
    expect(text(/^Staff note/)).toBeDisabled();
    post = () => ({ status: 201, body: DETAIL });
    await userEvent.click(screen.getByRole('button', { name: 'Send again' }));
    await waitFor(() => expect(router.state.location.pathname).toBe(`${BASE}/${ADJUSTMENT}`));
    expect(posts).toHaveLength(2);
    expect(posts[1]).toEqual(posts[0]);
  });

  it.each([
    ['RESERVED_STOCK_PROTECTED', /an adjustment never takes reserved stock/],
    ['NEGATIVE_STOCK_NOT_ALLOWED', /changed it in the meantime/],
    ['INVALID_LOCATION', /active storage location of one of your warehouses, and this one/],
    ['RESOURCE_NOT_FOUND', /not known to the inventory/],
    ['IDEMPOTENCY_KEY_REUSED', /./],
  ])('explains %s and keeps the entries', async (code, message) => {
    post = () => problem(422, code);
    open(FORM);
    await reason('Lost');
    await userEvent.type(text(/^Quantity to remove/), '1');
    await staffNote();
    await review();
    await confirm('Remove 1 unit from stock');
    const alert = (await screen.findByText('The stock was not changed')).closest('[role="alert"]');
    expect(alert).toHaveTextContent(message);
    expect(text(/^Quantity to remove/)).toHaveValue('1');
  });

  it('shows the errors of the server at their fields', async () => {
    post = () =>
      problem(422, 'VALIDATION_FAILED', [
        { field: 'quantityDelta', code: 'INVALID', message: 'is too strange' },
        { field: 'note', code: 'SIZE', message: 'is too long' },
      ]);
    open(FORM);
    await reason('Lost');
    await userEvent.type(text(/^Quantity to remove/), '1');
    await staffNote();
    await review();
    await confirm('Remove 1 unit from stock');
    expect(await screen.findByText('is too strange')).toBeInTheDocument();
    expect(screen.getByText('is too long')).toBeInTheDocument();
  });

  it('asks before entries are left behind', async () => {
    const router = open(FORM);
    await reason('Lost');
    await userEvent.click(screen.getByRole('link', { name: 'Choose other stock' }));
    expect(await screen.findByText(/Your changes on this adjustment/)).toBeInTheDocument();
    expect(router.state.location.pathname).toBe(FORM);
  });

  it('does not allow a location that is not for storage', async () => {
    open(`${BASE}/new/${PRODUCT}/${QUARANTINE}`);
    expect(await screen.findByText('This location cannot be adjusted')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Review adjustment' })).toBeDisabled();
  });
});

describe('damaged stock', () => {
  const fill = async (damage: string) => {
    await reason('Damaged');
    await userEvent.type(text(/^Quantity to remove/), '2');
    await userEvent.click(screen.getByRole('combobox', { name: /What is wrong/ }));
    await userEvent.click(await screen.findByRole('option', { name: damage }));
    await userEvent.click(await screen.findByRole('combobox', { name: /Quarantine location/ }));
    await userEvent.click(await screen.findByRole('option', { name: 'Q-01' }));
    await staffNote();
  };

  it('requires the reason, the quarantine location and, for Other, a note to the seller', async () => {
    open(FORM);
    await reason('Damaged');
    await review();
    expect(await screen.findByText('Select what is wrong with the goods')).toBeInTheDocument();
    expect(screen.getByText('Select where the damaged goods are put')).toBeInTheDocument();
    await userEvent.click(screen.getByRole('combobox', { name: /What is wrong/ }));
    await userEvent.click(await screen.findByRole('option', { name: 'Other' }));
    await review();
    expect(
      await screen.findByText('Required for “Other”: tell the seller what is wrong'),
    ).toBeInTheDocument();
    expect(posts).toHaveLength(0);
  });

  it('sends the reason, the location and the photos, and shows the lot', async () => {
    open(FORM);
    await fill('Defective');
    const group = screen.getByRole('group', { name: 'Photos of the damage' });
    const input = group.querySelector<HTMLInputElement>('input[type="file"][multiple]');
    await userEvent.upload(
      input as HTMLInputElement,
      new File(['abc'], 'torn.jpg', { type: 'image/jpeg' }),
    );
    await waitFor(() => expect(within(group).queryByRole('status')).not.toBeInTheDocument());
    await review();
    const dialog = await screen.findByRole('dialog');
    expect(dialog).toHaveTextContent('into a new quarantine lot at Q-01, with 1 photo');
    await confirm('Remove 2 units from stock');

    expect(await screen.findByText('QL-00000007: Awaiting decision')).toBeInTheDocument();
    expect(posts[0]?.body).toEqual({
      productId: PRODUCT,
      locationId: AT,
      reasonCode: 'DAMAGED',
      quantityDelta: -2,
      note: 'Counted twice',
      damageReasonCode: 'DEFECTIVE',
      quarantineLocationId: QUARANTINE,
      attachmentIds: [PHOTO],
    });
  });

  it.each([
    ['QUARANTINE_LOCATION_REQUIRED', 'Select an active quarantine location of this warehouse'],
    ['REJECTION_NOTE_REQUIRED', 'Required for “Other”: tell the seller what is wrong'],
    ['DAMAGE_REASON_REQUIRED', 'Select what is wrong with the goods'],
  ])('shows %s at its field', async (code, message) => {
    post = () => problem(422, code);
    open(FORM);
    await fill('Damaged');
    await review();
    await confirm('Remove 2 units from stock');
    expect(await screen.findByText(message)).toBeInTheDocument();
  });
});

describe('serialized units', () => {
  beforeEach(() => {
    trackingMode = 'SERIALIZED';
    items = () => paged([{ ...ITEM, trackingMode: 'SERIALIZED' }]);
  });
  const scan = (barcode: string) =>
    userEvent.type(text(/Scan a unit barcode/), `${barcode}{Enter}`);
  const row = (barcode: string) => screen.getByRole('group', { name: `Unit ${barcode}` });

  it('offers no count correction and marks refused barcodes at their row', async () => {
    post = () =>
      problem(422, 'UNKNOWN_UNIT_BARCODE', [
        { field: 'unitBarcodes[1]', code: 'UNKNOWN_UNIT_BARCODE', message: 'unknown' },
      ]);
    open(FORM);
    await reason('Lost');
    expect(screen.queryByRole('radio', { name: /^Count correction/ })).not.toBeInTheDocument();
    await scan('U-1');
    await scan('U-2');
    expect(result()).toHaveTextContent('−2 removed');
    await staffNote();
    await review();
    await confirm('Remove 2 units from stock');
    await waitFor(() => expect(row('U-2')).toHaveAttribute('aria-invalid', 'true'));
    expect(row('U-2')).toHaveTextContent('Not an available unit of this product at this location');
    expect(row('U-1')).not.toHaveAttribute('aria-invalid');
    expect(posts[0]?.body).toMatchObject({ unitBarcodes: ['U-1', 'U-2'] });
    expect(posts[0]?.body).not.toHaveProperty('quantityDelta');
    // the mark stays when another row is removed
    await userEvent.click(screen.getByRole('button', { name: 'Remove U-1' }));
    expect(row('U-2')).toHaveAttribute('aria-invalid', 'true');
  });

  it.each([
    ['RESERVED_STOCK_PROTECTED', 'Lost', 'Reserved for an order', 'Remove 2 units from stock'],
    ['UNIT_WAREHOUSE_MISMATCH', 'Found', 'another warehouse', 'Add 2 units to stock'],
  ])('finds the rows that %s does not name', async (code, chosen, mark, button) => {
    post = () => problem(422, code);
    // U-1 is the reserved unit, respectively the one that was lost here
    units = () => paged([{ barcode: 'U-1' }]);
    open(FORM);
    await reason(chosen);
    await scan('U-1');
    await scan('U-2');
    await staffNote();
    await review();
    await confirm(button);
    const marked = code === 'RESERVED_STOCK_PROTECTED' ? 'U-1' : 'U-2';
    await waitFor(() => expect(row(marked)).toHaveTextContent(mark));
    expect(last(UNITS)?.get('status')).toBe(chosen === 'Lost' ? 'RESERVED' : 'LOST');
  });
});

describe('a long list of barcodes', () => {
  it('draws the newest rows and all of them on demand', async () => {
    const barcodes = Array.from({ length: 101 }, (_, n) => `U-${n}`);
    render(
      <MantineProvider theme={theme} env="test">
        <BarcodeList
          barcodes={barcodes}
          problems={{}}
          scan=""
          error={undefined}
          disabled={false}
          inputRef={null}
          max={2000}
          onScanText={() => {}}
          onChange={() => {}}
        />
      </MantineProvider>,
    );
    expect(screen.queryByRole('group', { name: 'Unit U-0' })).not.toBeInTheDocument();
    await userEvent.click(screen.getByRole('button', { name: 'Show all 101 units' }));
    expect(screen.getByRole('group', { name: 'Unit U-0' })).toBeInTheDocument();
  });
});

describe('choosing what to adjust', () => {
  it('offers the locations with the product and any other one for what was found', async () => {
    const router = open(`${BASE}/new?productId=${PRODUCT}`);
    expect(await screen.findByRole('link', { name: 'A-01 (WH1)' })).toHaveAttribute('href', FORM);
    // the manager's only warehouse needs no choice
    await userEvent.type(
      await screen.findByRole('textbox', { name: 'Location where it was found' }),
      'q-01{Enter}',
    );
    expect(await screen.findByText(/Only stock at a storage location/)).toBeInTheDocument();
    await userEvent.click(await screen.findByRole('button', { name: 'B-02' }));
    await waitFor(() =>
      expect(router.state.location.pathname).toBe(`${BASE}/new/${PRODUCT}/${ELSEWHERE}`),
    );
  });
});

describe('the history', () => {
  it('filters by reason and opens one adjustment', async () => {
    const router = open(`${BASE}?reason=DAMAGED`);
    expect(await screen.findByText('Damaged (Defective)')).toBeInTheDocument();
    expect(last(API)?.get('reason')).toBe('DAMAGED');
    expect(last(API)?.get('sort')).toBe('createdAt,desc');
    await userEvent.click(screen.getByRole('link', { name: /View adjustment of CABLE-1/ }));
    await waitFor(() => expect(router.state.location.pathname).toBe(`${BASE}/${ADJUSTMENT}`));
    expect(await screen.findByText('Fell off the shelf')).toBeInTheDocument();
    expect(screen.getByText('Two cables are torn')).toBeInTheDocument();
    expect(await screen.findByRole('link', { name: 'Q-01' })).toBeInTheDocument();
    expect(await screen.findByText('QL-00000007: Awaiting decision')).toBeInTheDocument();
  });

  it('shows an error for an unknown adjustment', async () => {
    open(`${BASE}/${id(999)}`);
    expect(await screen.findByRole('button', { name: /try again|retry/i })).toBeInTheDocument();
  });
});
