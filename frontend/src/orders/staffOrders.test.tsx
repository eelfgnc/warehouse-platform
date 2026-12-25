import { MantineProvider } from '@mantine/core';
import { Notifications, notifications } from '@mantine/notifications';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { render, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { useAuth } from 'react-oidc-context';
import { createMemoryRouter, RouterProvider } from 'react-router-dom';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { AppRoutes } from '../routes';
import { fakeAuth } from '../test/auth';
import { theme } from '../theme';
import type { StaffOrder, StaffOrderSummary } from './staffTypes';
import type { OrderStatus } from './types';

vi.mock('react-oidc-context', () => ({ useAuth: vi.fn(), hasAuthParams: () => false }));
// Mantine scrolls to the chosen option of a select, which jsdom does not implement.
Element.prototype.scrollIntoView ??= () => {};

const ID = '0198c0de-0000-7000-8000-000000000201';
const SELLER = '0198c0de-0000-7000-8000-000000000301';
const WH = '0198c0de-0000-7000-8000-000000000401';
const PICKER = 'aaaaaaaa-0000-4000-8000-000000000001';
const UNKNOWN = 'bbbbbbbb-0000-4000-8000-000000000002';
const API = '/api/v1/ops/fulfillment-orders';
const BASE = '/warehouse/orders';

const ORDER: StaffOrder = {
  id: ID,
  orderNumber: 'FO-00000201',
  type: 'STANDARD',
  status: 'READY_FOR_PICKING',
  sellerId: SELLER,
  warehouseId: WH,
  externalOrderReference: 'ETSY-77',
  recipient: {
    name: 'Ada Buyer',
    phone: '+15551234567',
    email: 'ada@example.test',
    address: { line1: '5 Elm Street', city: 'Springfield', country: 'US' },
  },
  lines: [
    {
      lineId: 'l-1',
      productId: 'p-1',
      sku: 'MUG-1',
      productName: 'Coffee Mug',
      trackingMode: 'QUANTITY',
      quantity: 2,
    },
    {
      lineId: 'l-2',
      productId: 'p-2',
      sku: 'CAM-1',
      productName: 'Camera',
      trackingMode: 'SERIALIZED',
      quantity: 1,
    },
  ],
  pickList: [
    {
      allocationId: 'a-1',
      productId: 'p-1',
      sku: 'MUG-1',
      locationId: 'loc-10',
      locationCode: 'A-10',
      quantity: 2,
      units: [],
    },
    {
      allocationId: 'a-2',
      productId: 'p-2',
      sku: 'CAM-1',
      locationId: 'loc-2',
      locationCode: 'A-2',
      quantity: 1,
      units: [{ unitId: 'u-1', barcode: 'IU0000012345', manufacturerSerial: 'SN-9' }],
    },
  ],
  packingAttachmentIds: [],
  readyForPickingAt: '2026-12-02T10:00:00.000Z',
  createdAt: '2026-12-01T10:00:00.000Z',
  updatedAt: '2026-12-02T10:00:00.000Z',
  version: 3,
};

const SUMMARY: StaffOrderSummary = {
  id: ID,
  orderNumber: 'FO-00000201',
  type: 'STANDARD',
  status: 'READY_FOR_PICKING',
  sellerId: SELLER,
  warehouseId: WH,
  externalOrderReference: 'ETSY-77',
  lineCount: 2,
  totalQuantity: 1500,
  recipient: { country: 'US' },
  createdAt: '2026-12-01T10:00:00.000Z',
  updatedAt: '2026-12-02T10:00:00.000Z',
  version: 3,
};

interface Call {
  method: string;
  path: string;
  search: URLSearchParams;
  body: unknown;
  key: string | null;
}
type Reply = { status?: number; body: unknown };
const problem = (status: number, code: string, errors?: object[]): Reply => ({
  status,
  body: { status, code, title: code, errors },
});
const paged = (content: unknown[]): Reply => ({
  body: {
    content,
    page: {
      number: 0,
      size: 20,
      totalElements: content.length,
      totalPages: content.length ? 1 : 0,
    },
  },
});

const calls: Call[] = [];
let order: StaffOrder;
let listReply: () => Reply;
let detailReply: Reply | undefined;
/** Answers the cancel command; may throw to lose the answer. */
let write: (call: Call) => Reply;

const cancelled = (): Reply => {
  order = {
    ...order,
    status: 'CANCELLED',
    cancelledFromStatus: order.status,
    cancelledAt: '2026-12-03T10:00:00.000Z',
    cancelledByRole: 'WAREHOUSE_MANAGER',
    cancelledBy: PICKER,
    cancellationReasonCode: 'ITEM_NOT_FOUND',
    cancellationNote: 'Shelf is empty',
    version: order.version + 1,
  };
  return { body: order };
};

beforeEach(() => {
  calls.length = 0;
  order = ORDER;
  listReply = () => paged([SUMMARY]);
  detailReply = undefined;
  write = cancelled;
  notifications.clean();
  vi.stubGlobal('fetch', async (request: Request) => {
    const url = new URL(request.url);
    const text = await request.text();
    const call: Call = {
      method: request.method,
      path: url.pathname,
      search: url.searchParams,
      body: text ? JSON.parse(text) : undefined,
      key: request.headers.get('Idempotency-Key'),
    };
    calls.push(call);
    const reply = answer(call);
    return new Response(JSON.stringify(reply.body), {
      status: reply.status ?? 200,
      headers: { 'Content-Type': 'application/json' },
    });
  });
});

function answer(call: Call): Reply {
  if (call.method !== 'GET') return write(call);
  if (call.path === API) return listReply();
  if (call.path === `${API}/${ID}`) return detailReply ?? { body: order };
  if (call.path === `/api/v1/sellers/${SELLER}`) {
    return { body: { id: SELLER, companyName: 'Acme Goods', provisioningStatus: 'SYNCED' } };
  }
  if (call.path === '/api/v1/warehouses') return paged([{ id: WH, code: 'WH1', name: 'Main' }]);
  if (call.path === '/api/v1/products/p-1') return { body: { id: 'p-1', barcode: '4006381' } };
  if (call.path === '/api/v1/products/p-2') return { body: { id: 'p-2' } };
  if (call.path === '/api/v1/staff-members') {
    return paged([{ id: 's-9', keycloakUserId: PICKER, firstName: 'Pat', lastName: 'Sample' }]);
  }
  return problem(404, 'RESOURCE_NOT_FOUND');
}

const sent = () => calls.filter((c) => c.method !== 'GET');
const lastList = () => calls.filter((c) => c.path === API).at(-1)?.search;

function open(path: string, roles: string[] = ['WAREHOUSE_WORKER']) {
  vi.mocked(useAuth).mockReturnValue(fakeAuth({ roles }));
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  const router = createMemoryRouter([{ path: '*', element: <AppRoutes /> }], {
    initialEntries: [path],
  });
  render(
    <MantineProvider theme={theme} env="test">
      <Notifications />
      <QueryClientProvider client={client}>
        <RouterProvider router={router} />
      </QueryClientProvider>
    </MantineProvider>,
  );
  return userEvent.setup();
}

const openDetail = (roles?: string[]) => open(`${BASE}/${ID}`, roles);
const heading = () => screen.findByRole('heading', { name: ORDER.orderNumber });
const cancelButton = () => screen.queryByRole('button', { name: 'Cancel order' });
const row = (label: string, name: string) =>
  within(screen.getByRole('table', { name: label })).getByRole('row', {
    name: new RegExp(`^${name}`),
  });

async function openDialog(user: ReturnType<typeof userEvent.setup>) {
  await user.click(await screen.findByRole('button', { name: 'Cancel order' }));
  return within(await screen.findByRole('dialog'));
}

describe('staff order list', () => {
  it('lists orders without the recipient name', async () => {
    open(BASE);
    expect(await screen.findByRole('link', { name: ORDER.orderNumber })).toHaveAttribute(
      'href',
      `${BASE}/${ID}`,
    );
    expect(await screen.findByText('Acme Goods')).toBeInTheDocument();
    expect(await screen.findByRole('cell', { name: 'WH1' })).toBeInTheDocument();
    expect(screen.getByRole('cell', { name: 'US' })).toBeInTheDocument();
    expect(screen.getByRole('cell', { name: '1,500' })).toBeInTheDocument();
    expect(screen.queryByText('Ada Buyer')).not.toBeInTheDocument();
    expect(lastList()?.getAll('sort')).toEqual(['createdAt,desc']);
    expect(lastList()?.getAll('status')).toEqual([]);
  });

  it('switches between the work lists', async () => {
    const user = open(BASE);
    await screen.findByRole('link', { name: ORDER.orderNumber });
    const lists: [string, string, OrderStatus[]][] = [
      ['To pick', 'Orders to pick', ['READY_FOR_PICKING', 'PICKING']],
      ['To pack', 'Orders to pack', ['PICKED']],
      ['To ship', 'Orders to ship', ['PACKED']],
      ['All orders', 'Orders', []],
    ];
    for (const [button, title, status] of lists) {
      await user.click(screen.getByRole('button', { name: button }));
      expect(await screen.findByRole('heading', { name: title })).toBeInTheDocument();
      await waitFor(() => expect(lastList()?.getAll('status')).toEqual(status));
      expect(screen.getByRole('button', { name: button })).toHaveAttribute('aria-pressed', 'true');
    }
  });

  it('sends the filters of the address and ignores a broken ID', async () => {
    open(`${BASE}?type=RETURN_TO_SELLER&q=ETSY-77&warehouseId=${WH}&sellerId=nonsense`);
    await screen.findByRole('link', { name: ORDER.orderNumber });
    expect(lastList()?.get('type')).toBe('RETURN_TO_SELLER');
    expect(lastList()?.get('q')).toBe('ETSY-77');
    expect(lastList()?.get('warehouseId')).toBe(WH);
    expect(lastList()?.has('sellerId')).toBe(false);
  });

  it('offers to clear the filters of an empty list', async () => {
    listReply = () => paged([]);
    const user = open(`${BASE}?status=PACKED`);
    await user.click(await screen.findByRole('button', { name: 'Clear filters' }));
    expect(await screen.findByText('No orders')).toBeInTheDocument();
  });

  it('shows an error with a retry', async () => {
    listReply = () => problem(500, 'INTERNAL_ERROR');
    const user = open(BASE);
    expect(await screen.findByText(/Something went wrong on our side/)).toBeInTheDocument();
    listReply = () => paged([SUMMARY]);
    await user.click(screen.getByRole('button', { name: 'Try again' }));
    expect(await screen.findByRole('link', { name: ORDER.orderNumber })).toBeInTheDocument();
  });

  it('is not open to sellers', async () => {
    open(BASE, ['SELLER']);
    expect(await screen.findByText('Access denied')).toBeInTheDocument();
    expect(calls.some((c) => c.path.startsWith('/api/v1/ops'))).toBe(false);
  });
});

describe('staff order detail', () => {
  it('shows the pick list in location order with barcodes', async () => {
    openDetail();
    await heading();
    const table = screen.getByRole('table', { name: 'Pick list' });
    const rows = within(table).getAllByRole('row').slice(1);
    expect(rows.map((r) => within(r).getAllByRole('cell')[0]?.textContent)).toEqual([
      'A-2',
      'A-10',
    ]);
    expect(rows[0]).toHaveTextContent('IU0000012345 (serial SN-9)');
    expect(rows[0]).toHaveTextContent('Camera');
    expect(await within(table).findByText('4006381')).toBeInTheDocument();
    expect(await within(table).findByText('None')).toBeInTheDocument();
    expect(row('Recipient', 'Name')).toHaveTextContent('Ada Buyer');
    expect(await screen.findByText('WH1 - Main')).toBeInTheDocument();
  });

  it('gives a worker short IDs and no cancel action', async () => {
    order = {
      ...ORDER,
      status: 'PICKED',
      pickedAt: '2026-12-03T10:00:00.000Z',
      pickedBy: PICKER,
    };
    openDetail();
    await heading();
    expect(row('Order', 'Picked')).toHaveTextContent('by User aaaaaaaa');
    expect(cancelButton()).not.toBeInTheDocument();
    expect(calls.some((c) => c.path.startsWith('/api/v1/staff-members'))).toBe(false);
  });

  it('names the staff for a manager and keeps the short ID for unknown users', async () => {
    order = {
      ...ORDER,
      status: 'PACKED',
      pickedAt: '2026-12-03T10:00:00.000Z',
      pickedBy: PICKER,
      packedAt: '2026-12-03T11:00:00.000Z',
      packedBy: UNKNOWN,
      parcel: {
        weightGrams: 1250,
        lengthMm: 300,
        widthMm: 200,
        heightMm: 100,
        attachmentIds: ['f-1'],
      },
    };
    openDetail(['WAREHOUSE_MANAGER']);
    await heading();
    await waitFor(() => expect(row('Order', 'Picked')).toHaveTextContent('by Pat Sample'));
    expect(row('Order', 'Packed')).toHaveTextContent('by User bbbbbbbb');
    const lookups = calls.filter((c) => c.path.startsWith('/api/v1/staff-members'));
    expect(lookups).toHaveLength(1);
    expect(row('Parcel', 'Weight')).toHaveTextContent('1,250 g');
    expect(row('Parcel', 'Packing photos')).toHaveTextContent('1');
  });

  it('shows a return order without cancel action, also to an admin', async () => {
    order = { ...ORDER, type: 'RETURN_TO_SELLER', quarantineLotId: 'lot-1', pickList: [] };
    openDetail(['ADMIN']);
    await heading();
    expect(row('Order', 'Type')).toHaveTextContent('Return to seller');
    expect(screen.getByText('There is no pick list for this order.')).toBeInTheDocument();
    expect(cancelButton()).not.toBeInTheDocument();
  });

  it.each<[string, OrderStatus, boolean]>([
    ['WAREHOUSE_MANAGER', 'READY_FOR_PICKING', true],
    ['WAREHOUSE_MANAGER', 'PICKING', true],
    ['WAREHOUSE_MANAGER', 'ON_HOLD', false],
    ['WAREHOUSE_MANAGER', 'PICKED', false],
    ['ADMIN', 'AWAITING_RESERVATION', true],
    ['ADMIN', 'ON_HOLD', true],
    ['ADMIN', 'PACKED', false],
    ['ADMIN', 'CANCELLED', false],
    ['WAREHOUSE_WORKER', 'PICKING', false],
  ])('for %s and %s offers cancelling: %s', async (role, status, offered) => {
    order = { ...ORDER, status };
    openDetail([role]);
    await heading();
    expect(Boolean(cancelButton())).toBe(offered);
  });

  it('shows why an order is on hold', async () => {
    order = {
      ...ORDER,
      status: 'ON_HOLD',
      warehouseId: undefined,
      pickList: [],
      holdReason: 'INSUFFICIENT_STOCK',
      holdShortages: [
        {
          productId: 'p-1',
          sku: 'MUG-1',
          requested: 2,
          availableTotal: 0,
          reason: 'INSUFFICIENT_STOCK',
        },
      ],
    };
    openDetail(['ADMIN']);
    expect(await screen.findByText('This order is on hold')).toBeInTheDocument();
    expect(screen.getByText(/MUG-1: Not enough stock \(requested 2/)).toBeInTheDocument();
    expect(row('Order', 'Warehouse')).toHaveTextContent('Not assigned yet');
    expect(screen.queryByRole('button', { name: 'Try again' })).not.toBeInTheDocument();
  });

  it('shows an order that cannot be found', async () => {
    detailReply = problem(404, 'RESOURCE_NOT_FOUND');
    openDetail();
    expect(await screen.findByText(/could not find/)).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Back to orders' })).toHaveAttribute('href', BASE);
  });
});

describe('cancelling as staff', () => {
  it('requires a reason and sends code, note, version and key', async () => {
    order = { ...ORDER, status: 'PICKING' };
    const user = openDetail(['WAREHOUSE_MANAGER']);
    const dialog = await openDialog(user);
    expect(dialog.getByText(/Picking has started/)).toBeInTheDocument();
    await user.click(dialog.getByRole('button', { name: 'Confirm cancellation' }));
    expect(await dialog.findByText('Select a reason')).toBeInTheDocument();
    expect(sent()).toHaveLength(0);

    await user.click(dialog.getByRole('radio', { name: /could not be found/ }));
    await user.type(dialog.getByRole('textbox', { name: /Staff note/ }), ' Shelf is empty ');
    await user.click(dialog.getByRole('button', { name: 'Confirm cancellation' }));
    expect(await screen.findByText(`${ORDER.orderNumber} was cancelled.`)).toBeInTheDocument();
    expect(sent()[0]).toMatchObject({
      path: `${API}/${ID}/cancel`,
      body: { version: 3, reasonCode: 'ITEM_NOT_FOUND', note: 'Shelf is empty' },
    });
    expect(sent()[0]?.key).toBeTruthy();
    expect(row('Cancellation', 'Reason')).toHaveTextContent('Item could not be found');
    expect(row('Cancellation', 'Staff note')).toHaveTextContent('Shelf is empty');
    await waitFor(() =>
      expect(row('Cancellation', 'Cancelled by')).toHaveTextContent(
        'Warehouse manager, Pat Sample',
      ),
    );
  });

  it('maps field errors of the answer to the form', async () => {
    write = () =>
      problem(422, 'VALIDATION_FAILED', [{ field: 'note', message: 'must not contain NUL' }]);
    const user = openDetail(['ADMIN']);
    const dialog = await openDialog(user);
    await user.click(dialog.getByRole('radio', { name: 'Other reason' }));
    await user.click(dialog.getByRole('button', { name: 'Confirm cancellation' }));
    expect(await dialog.findByText('must not contain NUL')).toBeInTheDocument();
  });

  it('asks to check again after a conflict', async () => {
    write = () => {
      order = { ...order, version: 4 };
      return problem(409, 'CONCURRENT_MODIFICATION');
    };
    const user = openDetail(['ADMIN']);
    const dialog = await openDialog(user);
    await user.click(dialog.getByRole('radio', { name: 'Item damaged' }));
    await user.click(dialog.getByRole('button', { name: 'Confirm cancellation' }));
    expect(await dialog.findByText(/changed in the meantime, possibly/)).toBeInTheDocument();
    await waitFor(() =>
      expect(dialog.getByRole('button', { name: 'Confirm cancellation' })).toBeDisabled(),
    );
  });

  it('explains that a picked order cannot be cancelled', async () => {
    write = () => {
      order = { ...order, status: 'PICKED', version: 4 };
      return problem(409, 'CANCELLATION_NOT_ALLOWED');
    };
    const user = openDetail(['ADMIN']);
    const dialog = await openDialog(user);
    await user.click(dialog.getByRole('radio', { name: 'Item damaged' }));
    await user.click(dialog.getByRole('button', { name: 'Confirm cancellation' }));
    expect(await dialog.findByText(/cannot be cancelled in its current state/)).toBeInTheDocument();
    await waitFor(() => expect(cancelButton()).not.toBeInTheDocument());
  });

  it('repeats a lost command with the same key', async () => {
    write = () => {
      write = cancelled;
      throw new TypeError('network');
    };
    const user = openDetail(['ADMIN']);
    const dialog = await openDialog(user);
    await user.click(dialog.getByRole('radio', { name: 'Item damaged' }));
    await user.click(dialog.getByRole('button', { name: 'Confirm cancellation' }));
    expect(await dialog.findByText(/could not confirm/)).toBeInTheDocument();
    await user.click(dialog.getByRole('button', { name: 'Confirm cancellation' }));
    expect(await screen.findByText(`${ORDER.orderNumber} was cancelled.`)).toBeInTheDocument();
    expect(sent()).toHaveLength(2);
    expect(sent()[1]?.key).toBe(sent()[0]?.key);
  });

  it('says so when the lost command had worked', async () => {
    write = () => {
      cancelled();
      throw new TypeError('network');
    };
    const user = openDetail(['ADMIN']);
    const dialog = await openDialog(user);
    await user.click(dialog.getByRole('radio', { name: 'Item damaged' }));
    await user.click(dialog.getByRole('button', { name: 'Confirm cancellation' }));
    expect(await dialog.findByText(/There is nothing left to do/)).toBeInTheDocument();
  });
});
