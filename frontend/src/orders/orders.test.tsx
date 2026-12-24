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
import type { Order, OrderStatus, OrderSummary } from './types';

vi.mock('react-oidc-context', () => ({ useAuth: vi.fn(), hasAuthParams: () => false }));

const ID = '0198c0de-0000-7000-8000-000000000201';
const API = '/api/v1/fulfillment-orders';
const BASE = '/seller/orders';

const ORDER: Order = {
  id: ID,
  orderNumber: 'FO-00000201',
  type: 'STANDARD',
  status: 'READY_FOR_PICKING',
  externalOrderReference: 'ETSY-77',
  salesChannel: 'Etsy',
  recipient: {
    name: 'Ada Buyer',
    phone: '+15551234567',
    email: 'ada@example.com',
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
  packingAttachmentIds: [],
  readyForPickingAt: '2026-12-02T10:00:00.000Z',
  createdAt: '2026-12-01T10:00:00.000Z',
  updatedAt: '2026-12-02T10:00:00.000Z',
  version: 3,
};

const ON_HOLD: Order = {
  ...ORDER,
  status: 'ON_HOLD',
  readyForPickingAt: undefined,
  holdReason: 'INSUFFICIENT_STOCK',
  heldAt: '2026-12-02T10:00:00.000Z',
  reservationAttempts: 1,
  holdShortages: [
    {
      productId: 'p-1',
      sku: 'MUG-1',
      requested: 2,
      availableTotal: 5,
      reason: 'NOT_IN_SINGLE_WAREHOUSE',
    },
    {
      productId: 'p-2',
      sku: 'CAM-1',
      requested: 1,
      availableTotal: 0,
      reason: 'INSUFFICIENT_STOCK',
    },
  ],
};

const summary = (order: Order): OrderSummary => ({
  id: order.id,
  orderNumber: order.orderNumber,
  type: order.type,
  status: order.status,
  externalOrderReference: order.externalOrderReference,
  salesChannel: order.salesChannel,
  recipient: { name: order.recipient.name, country: order.recipient.address.country },
  lineCount: order.lines.length,
  createdAt: order.createdAt,
  updatedAt: order.updatedAt,
  version: order.version,
});

interface Call {
  method: string;
  path: string;
  search: URLSearchParams;
  headers: Headers;
  body: Record<string, unknown> | undefined;
}
type Reply = { status?: number; body?: unknown } | Error;

const calls: Call[] = [];
let order: Order;
let listed: OrderSummary[];
/** Overrides the default answers; undefined falls through to them. */
let respond: (call: Call) => Reply | undefined;

const problem = (status: number, code: string, errors?: [string, string, string][]) => ({
  status,
  body: {
    status,
    code,
    title: code,
    correlationId: 'c-1',
    errors: errors?.map(([field, errorCode, message]) => ({ field, code: errorCode, message })),
  },
});

function defaults(call: Call): Reply {
  if (call.method === 'GET') {
    return call.path === API
      ? {
          body: {
            content: listed,
            page: { number: 0, size: 20, totalElements: listed.length, totalPages: 1 },
          },
        }
      : { body: order };
  }
  const status: OrderStatus = call.path.endsWith('/cancel') ? 'CANCELLED' : 'AWAITING_RESERVATION';
  order = {
    ...order,
    status,
    holdReason: undefined,
    holdShortages: undefined,
    heldAt: undefined,
    reservationAttempts: undefined,
    version: order.version + 1,
  };
  return { body: order };
}

const posts = () => calls.filter((c) => c.method === 'POST');

beforeEach(() => {
  calls.length = 0;
  order = ORDER;
  listed = [summary(ORDER)];
  respond = () => undefined;
  notifications.clean();
  vi.stubGlobal('fetch', async (request: Request) => {
    const url = new URL(request.url);
    const text = await request.text();
    const call: Call = {
      method: request.method,
      path: url.pathname,
      search: url.searchParams,
      headers: request.headers,
      body: text ? (JSON.parse(text) as Record<string, unknown>) : undefined,
    };
    calls.push(call);
    const reply = respond(call) ?? defaults(call);
    if (reply instanceof Error) throw reply;
    return new Response(JSON.stringify(reply.body), {
      status: reply.status ?? 200,
      headers: { 'Content-Type': 'application/json' },
    });
  });
});

function open(path: string) {
  vi.mocked(useAuth).mockReturnValue(fakeAuth({ roles: ['SELLER'] }));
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
  return { user: userEvent.setup(), router };
}

async function openDetail() {
  const result = open(`${BASE}/${ID}`);
  await screen.findByRole('heading', { name: 'FO-00000201' });
  return result;
}

async function openCancelDialog(user: ReturnType<typeof userEvent.setup>) {
  await user.click(screen.getByRole('button', { name: 'Cancel order' }));
  return screen.findByRole('dialog');
}

const confirmIn = (dialog: HTMLElement) =>
  within(dialog).getByRole('button', { name: 'Confirm cancellation' });

describe('order list (UC-FULFILLMENT-002)', () => {
  it('lists the orders, newest first, and opens one', async () => {
    const { user, router } = open(BASE);
    const link = await screen.findByRole('link', { name: 'FO-00000201' });
    const row = link.closest('tr') as HTMLElement;
    for (const text of ['Ready for picking', 'Standard', 'ETSY-77', 'Etsy', 'Ada Buyer (US)']) {
      expect(within(row).getByText(text)).toBeInTheDocument();
    }
    const get = calls.find((c) => c.path === API);
    expect(get?.search.get('sort')).toBe('createdAt,desc');
    await user.click(link);
    expect(router.state.location.pathname).toBe(`${BASE}/${ID}`);
  });

  it('takes the filters from the URL and sends them to the API', async () => {
    open(
      `${BASE}?status=ON_HOLD&status=AWAITING_RESERVATION&status=BOGUS&type=STANDARD&q=fo-00000201&createdFrom=2026-12-01&createdTo=2026-12-05`,
    );
    await screen.findByRole('link', { name: 'FO-00000201' });
    const search = calls.find((c) => c.path === API)?.search;
    expect(search?.getAll('status')).toEqual(['ON_HOLD', 'AWAITING_RESERVATION']);
    expect(search?.get('type')).toBe('STANDARD');
    expect(search?.get('q')).toBe('fo-00000201');
    expect(search?.get('createdFrom')).toBe(new Date(2026, 11, 1).toISOString());
    // exclusive: the start of the next day
    expect(search?.get('createdTo')).toBe(new Date(2026, 11, 6).toISOString());
  });

  it('writes a search into the URL and clears the filters from the empty state', async () => {
    listed = [];
    const { user, router } = open(BASE);
    expect(await screen.findByText('No orders yet')).toBeInTheDocument();
    await user.type(screen.getByRole('textbox', { name: 'Search' }), 'ETSY-1{Enter}');
    await waitFor(() => expect(router.state.location.search).toBe('?q=ETSY-1'));
    expect(await screen.findByText('No orders match the filters')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Clear filters' }));
    await waitFor(() => expect(router.state.location.search).toBe(''));
  });

  it('shows the error state', async () => {
    respond = () => problem(503, 'SERVICE_UNAVAILABLE');
    open(BASE);
    expect(await screen.findByText(/temporarily unavailable/)).toBeInTheDocument();
  });
});

describe('order detail (UC-FULFILLMENT-002)', () => {
  it('shows recipient, lines and reference, and neither carrier nor hold data', async () => {
    await openDetail();
    expect(screen.getByText('5 Elm Street, Springfield, US')).toBeInTheDocument();
    expect(screen.getByText('ada@example.com')).toBeInTheDocument();
    expect(screen.getByText('Coffee Mug')).toBeInTheDocument();
    expect(screen.getByText('ETSY-77')).toBeInTheDocument();
    expect(screen.queryByText('Carrier')).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Try again' })).not.toBeInTheDocument();
    expect(document.body.textContent).not.toMatch(/warehouse id|location/i);
  });

  it('shows carrier and tracking number of a shipped order', async () => {
    order = { ...ORDER, status: 'SHIPPED', carrier: 'UPS', trackingNumber: '1Z999' };
    await openDetail();
    expect(screen.getByText('UPS')).toBeInTheDocument();
    expect(screen.getByText('1Z999')).toBeInTheDocument();
  });

  it('shows the hold reason and the shortages without naming a warehouse', async () => {
    order = ON_HOLD;
    await openDetail();
    const hold = screen.getByRole('region', { name: 'On hold' });
    expect(within(hold).getByText('There is not enough stock for this order.')).toBeInTheDocument();
    expect(within(hold).getByText('Cannot be shipped together')).toBeInTheDocument();
    expect(within(hold).getByText('Not enough stock')).toBeInTheDocument();
    expect(within(hold).getByText(/Reservation attempts: 1/)).toBeInTheDocument();
    expect(hold.textContent).not.toMatch(/warehouse/i);
  });

  it('shows who cancelled and the fixed text of the reason code', async () => {
    order = {
      ...ORDER,
      status: 'CANCELLED',
      cancelledAt: '2026-12-03T10:00:00.000Z',
      cancelledFromStatus: 'PICKING',
      cancelledByRole: 'WAREHOUSE_MANAGER',
      cancellationReasonCode: 'ITEM_NOT_FOUND',
    };
    await openDetail();
    expect(screen.getByText('The warehouse team')).toBeInTheDocument();
    expect(screen.getByText('An item could not be found')).toBeInTheDocument();
    expect(screen.getByText('Picking')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Cancel order' })).not.toBeInTheDocument();
  });

  it('shows the own cancellation note', async () => {
    order = {
      ...ORDER,
      status: 'CANCELLED',
      cancelledByRole: 'SELLER',
      cancellationReason: 'Buyer changed their mind',
    };
    await openDetail();
    expect(screen.getByText('Buyer changed their mind')).toBeInTheDocument();
  });

  it('explains the pending reservation and reads the result on Refresh only', async () => {
    order = { ...ORDER, status: 'AWAITING_RESERVATION' };
    const { user } = await openDetail();
    expect(screen.getByText(/is being reserved/)).toBeInTheDocument();
    const reads = calls.length;
    order = ORDER;
    await user.click(screen.getByRole('button', { name: 'Refresh' }));
    expect(await screen.findByText('Ready for picking', { selector: 'span' })).toBeInTheDocument();
    expect(screen.queryByText(/is being reserved/)).not.toBeInTheDocument();
    expect(calls.length).toBe(reads + 1);
  });

  it('keeps the order and says so when a refresh fails', async () => {
    const { user } = await openDetail();
    respond = () => problem(503, 'SERVICE_UNAVAILABLE');
    await user.click(screen.getByRole('button', { name: 'Refresh' }));
    expect(await screen.findByText('Could not refresh the order')).toBeInTheDocument();
    expect(screen.getByRole('heading', { name: 'FO-00000201' })).toBeInTheDocument();
  });

  it('shows an error for an order that is not found', async () => {
    respond = () => problem(404, 'RESOURCE_NOT_FOUND');
    open(`${BASE}/${ID}`);
    expect(await screen.findByText(/could not find/)).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Back to orders' })).toBeInTheDocument();
  });
});

describe('cancel (UC-FULFILLMENT-003)', () => {
  it.each<OrderStatus>(['AWAITING_RESERVATION', 'ON_HOLD', 'READY_FOR_PICKING'])(
    'offers it for %s',
    async (status) => {
      order = { ...ORDER, status };
      await openDetail();
      expect(screen.getByRole('button', { name: 'Cancel order' })).toBeInTheDocument();
    },
  );

  it.each<OrderStatus>(['PICKING', 'PICKED', 'PACKED', 'SHIPPED', 'CANCELLED'])(
    'does not offer it for %s',
    async (status) => {
      order = { ...ORDER, status };
      await openDetail();
      expect(screen.queryByRole('button', { name: 'Cancel order' })).not.toBeInTheDocument();
    },
  );

  it('does not offer it for a return to seller', async () => {
    order = { ...ORDER, type: 'RETURN_TO_SELLER' };
    await openDetail();
    expect(screen.queryByRole('button', { name: 'Cancel order' })).not.toBeInTheDocument();
  });

  it('cancels with the seen version, the reason and an idempotency key', async () => {
    const { user } = await openDetail();
    const dialog = await openCancelDialog(user);
    await user.type(within(dialog).getByRole('textbox', { name: 'Reason' }), ' Sold out ');
    await user.click(confirmIn(dialog));
    expect(await screen.findByText('FO-00000201 was cancelled.')).toBeInTheDocument();
    expect(posts()[0]?.path).toBe(`${API}/${ID}/cancel`);
    expect(posts()[0]?.body).toEqual({ version: 3, reason: 'Sold out' });
    expect(posts()[0]?.headers.get('Idempotency-Key')).toMatch(/^[0-9a-f-]{36}$/);
    expect(await screen.findByText('Cancelled', { selector: 'span' })).toBeInTheDocument();
  });

  it('rejects a reason that is too long', async () => {
    const { user } = await openDetail();
    const dialog = await openCancelDialog(user);
    await user.click(within(dialog).getByRole('textbox', { name: 'Reason' }));
    await user.paste('x'.repeat(1001));
    await user.click(confirmIn(dialog));
    expect(await within(dialog).findByText('At most 1000 characters')).toBeInTheDocument();
    expect(posts()).toHaveLength(0);
  });

  it('handles CANCELLATION_NOT_ALLOWED: reloads and blocks the dialog', async () => {
    respond = (call) => {
      if (call.method !== 'POST') return undefined;
      order = { ...ORDER, status: 'PICKING', version: 4 };
      return problem(409, 'CANCELLATION_NOT_ALLOWED');
    };
    const { user } = await openDetail();
    const dialog = await openCancelDialog(user);
    await user.click(confirmIn(dialog));
    expect(
      await within(dialog).findByText('This order cannot be cancelled in its current state.'),
    ).toBeInTheDocument();
    await waitFor(() => expect(confirmIn(dialog)).toBeDisabled());
    expect(await screen.findByText('Picking', { selector: 'span' })).toBeInTheDocument();
  });

  it('says that the order was changed on a version conflict', async () => {
    respond = (call) => {
      if (call.method !== 'POST') return undefined;
      order = { ...ORDER, version: 4 };
      return problem(409, 'CONCURRENT_MODIFICATION');
    };
    const { user } = await openDetail();
    const dialog = await openCancelDialog(user);
    await user.click(confirmIn(dialog));
    expect(await within(dialog).findByText(/possibly by an earlier attempt/)).toBeInTheDocument();
    await waitFor(() => expect(confirmIn(dialog)).toBeDisabled());
  });

  it('repeats a lost answer with the same key', async () => {
    let lost = true;
    respond = (call) => {
      if (call.method !== 'POST' || !lost) return undefined;
      lost = false;
      return new TypeError('network');
    };
    const { user } = await openDetail();
    const dialog = await openCancelDialog(user);
    await user.click(confirmIn(dialog));
    expect(
      await within(dialog).findByText('We could not confirm that the order was cancelled'),
    ).toBeInTheDocument();
    await user.click(confirmIn(dialog));
    expect(await screen.findByText('FO-00000201 was cancelled.')).toBeInTheDocument();
    const [first, second] = posts().map((c) => c.headers.get('Idempotency-Key'));
    expect(second).toBe(first);
  });

  it('says that there is nothing left to do when the lost attempt had worked', async () => {
    respond = (call) => {
      if (call.method !== 'POST') return undefined;
      order = { ...ORDER, status: 'CANCELLED', version: 4 };
      return new TypeError('network');
    };
    const { user } = await openDetail();
    const dialog = await openCancelDialog(user);
    await user.click(confirmIn(dialog));
    expect(await within(dialog).findByText(/nothing left to do/)).toBeInTheDocument();
  });
});

describe('try again (UC-FULFILLMENT-004)', () => {
  const tryAgain = () => screen.getByRole('button', { name: 'Try again' });
  const failWith = (reply: Reply) => {
    respond = (call) => (call.method === 'POST' ? reply : undefined);
  };

  beforeEach(() => {
    order = ON_HOLD;
  });

  it('sends the version and shows that the reservation is pending', async () => {
    const { user } = await openDetail();
    await user.click(tryAgain());
    expect(await screen.findByText(/sent for reservation again/)).toBeInTheDocument();
    expect(posts()[0]?.path).toBe(`${API}/${ID}/retry-reservation`);
    expect(posts()[0]?.body).toEqual({ version: 3 });
    expect(posts()[0]?.headers.get('Idempotency-Key')).toMatch(/^[0-9a-f-]{36}$/);
    expect(await screen.findByText(/is being reserved/)).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Try again' })).not.toBeInTheDocument();
  });

  it('shows the short lines of INSUFFICIENT_STOCK and keeps the order on hold', async () => {
    failWith(
      problem(422, 'INSUFFICIENT_STOCK', [
        ['lines[1].quantity', 'INSUFFICIENT_STOCK', 'requested 1, available in total 0'],
      ]),
    );
    const { user } = await openDetail();
    await user.click(tryAgain());
    expect(
      await screen.findByText('CAM-1: Not enough stock (requested 1, available in total 0)'),
    ).toBeInTheDocument();
    expect(screen.getByText(/not enough available stock/)).toBeInTheDocument();
    expect(tryAgain()).toBeEnabled();
  });

  it('says "cannot be shipped together" without naming a warehouse', async () => {
    failWith(
      problem(422, 'INSUFFICIENT_STOCK', [
        ['lines[0].quantity', 'NOT_IN_SINGLE_WAREHOUSE', 'requested 2, available in total 5'],
      ]),
    );
    const { user } = await openDetail();
    await user.click(tryAgain());
    const message = await screen.findByText('These items cannot be shipped together.');
    expect(message.closest('[role="alert"]')?.textContent).not.toMatch(/warehouse/i);
  });

  it.each([
    ['PRODUCT_INACTIVE', 422, 'A selected product is no longer active.'],
    ['ORDER_NOT_ON_HOLD', 409, 'This order is not on hold.'],
    ['CONCURRENT_MODIFICATION', 409, /possibly by an earlier attempt/],
    ['SERVICE_UNAVAILABLE', 503, /temporarily unavailable/],
  ])('explains %s', async (code, status, message) => {
    failWith(problem(status, code));
    const { user } = await openDetail();
    await user.click(tryAgain());
    expect(await screen.findByText(message)).toBeInTheDocument();
  });

  it('keeps the key for a repeated attempt after a lost answer', async () => {
    failWith(new TypeError('network'));
    const { user } = await openDetail();
    await user.click(tryAgain());
    expect(
      await screen.findByText('We could not confirm that the order was tried again'),
    ).toBeInTheDocument();
    await user.click(tryAgain());
    await waitFor(() => expect(posts()).toHaveLength(2));
    const [first, second] = posts().map((c) => c.headers.get('Idempotency-Key'));
    expect(second).toBe(first);
  });

  it('says that there is nothing to try again when the order left the hold', async () => {
    respond = (call) => {
      if (call.method !== 'POST') return undefined;
      order = { ...ORDER, status: 'AWAITING_RESERVATION', version: 4 };
      return new TypeError('network');
    };
    const { user } = await openDetail();
    await user.click(tryAgain());
    expect(await screen.findByText(/nothing to try again/)).toBeInTheDocument();
  });
});
