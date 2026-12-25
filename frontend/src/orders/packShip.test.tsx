import { MantineProvider } from '@mantine/core';
import { Notifications, notifications } from '@mantine/notifications';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { act, fireEvent, render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { useAuth } from 'react-oidc-context';
import { createMemoryRouter, RouterProvider } from 'react-router-dom';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { AppRoutes } from '../routes';
import { fakeAuth } from '../test/auth';
import { theme } from '../theme';
import type { StaffOrder } from './staffTypes';
import type { OrderStatus } from './types';

vi.mock('react-oidc-context', () => ({ useAuth: vi.fn(), hasAuthParams: () => false }));
// Mantine scrolls to the chosen option of a select, which jsdom does not implement.
Element.prototype.scrollIntoView ??= () => {};

const ID = '0198c0de-0000-7000-8000-000000000201';
const WH = '0198c0de-0000-7000-8000-000000000401';
const LIST = '/api/v1/ops/fulfillment-orders';
const API = `${LIST}/${ID}`;
const BASE = '/warehouse/orders';
const DETAIL = `${BASE}/${ID}`;
const TO_SHIP = `?status=PACKED&warehouseId=${WH}`;

const PARCEL = {
  weightGrams: 1250,
  lengthMm: 305,
  widthMm: 200,
  heightMm: 100,
  attachmentIds: [],
};

const ORDER: StaffOrder = {
  id: ID,
  orderNumber: 'FO-00000201',
  type: 'STANDARD',
  status: 'PICKED',
  sellerId: '0198c0de-0000-7000-8000-000000000301',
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
  ],
  pickList: [],
  packingAttachmentIds: [],
  createdAt: '2026-12-01T10:00:00.000Z',
  updatedAt: '2026-12-02T10:00:00.000Z',
  version: 5,
};
const PACKED: StaffOrder = { ...ORDER, status: 'PACKED', parcel: PARCEL, version: 6 };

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

const calls: Call[] = [];
let order: StaffOrder;
/** Answers pack and ship; may throw to lose the answer. */
let write: (call: Call) => Reply;

/** What the server does with an accepted command. */
const accepted = (call: Call): Reply => {
  const { version, ...input } = call.body as Record<string, unknown>;
  order = call.path.endsWith('/pack')
    ? { ...order, status: 'PACKED', parcel: { ...PARCEL, ...input } }
    : { ...order, status: 'SHIPPED', ...input };
  order = { ...order, version: (version as number) + 1 };
  return { body: order };
};

beforeEach(() => {
  calls.length = 0;
  order = ORDER;
  write = accepted;
  act(() => notifications.clean());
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
  if (call.path === API) return { body: order };
  if (call.path === LIST) {
    const summary = { ...order, lineCount: 1, totalQuantity: 2, recipient: { country: 'US' } };
    const content = call.search.getAll('status').includes(order.status) ? [summary] : [];
    const page = { number: 0, size: 20, totalElements: content.length, totalPages: content.length };
    return { body: { content, page } };
  }
  if (call.path === '/api/v1/warehouses') {
    return {
      body: {
        content: [{ id: WH, code: 'IST', name: 'Istanbul' }],
        page: { number: 0, size: 100, totalElements: 1, totalPages: 1 },
      },
    };
  }
  return problem(404, 'RESOURCE_NOT_FOUND');
}

const sent = () => calls.filter((c) => c.method !== 'GET');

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
  return { router, client, user: userEvent.setup() };
}

const field = (name: RegExp) => screen.getByRole('textbox', { name });
const button = (name: string) => screen.getByRole('button', { name });
const confirmPacking = () => button('Confirm packing');
const confirmShipment = () => button('Confirm shipment');

async function openPack() {
  const view = open(`${DETAIL}/pack`);
  await screen.findByRole('heading', { name: 'Pack FO-00000201' });
  return view;
}

async function fillParcel(user: ReturnType<typeof userEvent.setup>) {
  await user.type(field(/^Weight \(/), '1,25');
  await user.type(field(/^Length/), '30.5');
  await user.type(field(/^Width/), '20');
  await user.type(field(/^Height/), '10');
}

async function openShip(roles?: string[]) {
  order = order.status === 'PICKED' ? PACKED : order;
  const view = open(`${DETAIL}/ship`, roles);
  await screen.findByRole('heading', { name: 'Ship FO-00000201' });
  return view;
}

async function fillShipment(user: ReturnType<typeof userEvent.setup>) {
  await user.type(field(/^Carrier/), ' DHL ');
  await user.type(field(/^Tracking number/), 'JD0140 ');
}

describe('the way to packing and shipping', () => {
  it.each<[string, OrderStatus, string | null]>([
    ['WAREHOUSE_WORKER', 'PICKED', 'Pack this order'],
    ['WAREHOUSE_MANAGER', 'PACKED', 'Ship this order'],
    ['WAREHOUSE_WORKER', 'PICKING', null],
    ['WAREHOUSE_WORKER', 'SHIPPED', null],
    ['ADMIN', 'PICKED', null],
    ['ADMIN', 'PACKED', null],
  ])('offers %s for a %s order: %s', async (role, status, name) => {
    order = { ...ORDER, status };
    open(DETAIL, [role]);
    await screen.findByRole('heading', { name: ORDER.orderNumber });
    const links = screen.queryAllByRole('link', { name: /(Pack|Ship) this order/ });
    expect(links.map((link) => link.textContent)).toEqual(name ? [name] : []);
  });

  it.each(['pack', 'ship'])('closes the %s page to an admin', async (step) => {
    open(`${DETAIL}/${step}`, ['ADMIN']);
    expect(await screen.findByRole('heading', { name: /access|forbidden|allowed/i })).toBeVisible();
    expect(calls).toHaveLength(0);
  });

  it('offers no next step to an admin in the list', async () => {
    order = PACKED;
    open(`${BASE}${TO_SHIP}`, ['ADMIN']);
    await screen.findByRole('link', { name: ORDER.orderNumber });
    expect(screen.queryByRole('link', { name: `Ship ${ORDER.orderNumber}` })).toBeNull();
  });

  it('leads from the list to pack back to that list', async () => {
    const { router, user } = open(`${BASE}?status=PICKED`);
    await user.click(await screen.findByRole('link', { name: 'Pack FO-00000201' }));
    await screen.findByRole('heading', { name: 'Pack FO-00000201' });
    await fillParcel(user);
    await user.click(confirmPacking());
    await screen.findByText('FO-00000201 is packed.');
    expect(router.state.location.search).toBe('?status=PICKED');
    expect(await screen.findByText('No orders match the filters')).toBeInTheDocument();
  });

  it('works through the list to ship and keeps its filters', async () => {
    order = PACKED;
    const { router, user } = open(`${BASE}${TO_SHIP}`);
    await user.click(await screen.findByRole('link', { name: 'Ship FO-00000201' }));
    await screen.findByRole('heading', { name: 'Ship FO-00000201' });
    expect(screen.getByRole('link', { name: 'Back to the list' })).toHaveAttribute(
      'href',
      `${BASE}${TO_SHIP}`,
    );
    await fillShipment(user);
    await user.click(confirmShipment());
    await screen.findByText('FO-00000201 is shipped.');
    expect(router.state.location.pathname).toBe(BASE);
    expect(router.state.location.search).toBe(TO_SHIP);
    expect(await screen.findByText('No orders match the filters')).toBeInTheDocument();
  });
});

describe('packing (UC-FULFILLMENT-011)', () => {
  it('records the parcel in grams and millimetres, without photo IDs', async () => {
    const { router, user } = await openPack();
    expect(screen.getByRole('table', { name: 'Contents of the parcel' })).toHaveTextContent(
      'MUG-1Coffee Mug2',
    );
    expect(field(/^Weight \(kg\)/)).toHaveFocus();
    await fillParcel(user);
    expect(screen.getByText('= 1,250 g')).toBeInTheDocument();
    expect(screen.getByText('= 305 mm')).toBeInTheDocument();
    await user.click(confirmPacking());

    await screen.findByText('FO-00000201 is packed.');
    expect(router.state.location.pathname).toBe(DETAIL);
    expect(sent()[0]?.path).toBe(`${API}/pack`);
    expect(sent()[0]?.key).toMatch(/^[0-9a-f-]{36}$/);
    expect(sent()[0]?.body).toStrictEqual({
      version: 5,
      weightGrams: 1250,
      lengthMm: 305,
      widthMm: 200,
      heightMm: 100,
    });
    expect(await screen.findByRole('link', { name: 'Ship this order' })).toBeInTheDocument();
  });

  it('takes grams and millimetres as they are', async () => {
    const { user } = await openPack();
    await user.click(screen.getByRole('radio', { name: 'g' }));
    await user.click(screen.getByRole('radio', { name: 'mm' }));
    await user.type(field(/^Weight \(g\)/), '800');
    await user.type(field(/^Length \(mm\)/), '300');
    await user.type(field(/^Width \(mm\)/), '200');
    await user.type(field(/^Height \(mm\)/), '100');
    await user.click(confirmPacking());
    await screen.findByText('FO-00000201 is packed.');
    expect(sent()[0]?.body).toMatchObject({ weightGrams: 800, lengthMm: 300, heightMm: 100 });
  });

  it('checks the limits, and Enter never records', async () => {
    const { user } = await openPack();
    await user.click(confirmPacking());
    expect(screen.getByText('Enter the weight')).toBeInTheDocument();
    expect(screen.getByText('Enter the height')).toBeInTheDocument();
    await user.type(field(/^Weight/), '1001');
    await user.type(field(/^Length/), '301');
    await user.type(field(/^Width/), '1,25');
    await user.type(field(/^Height/), '0{Enter}');
    await user.click(confirmPacking());
    expect(screen.getByText('At most 1,000 kg', { selector: '[id$="-error"]' })).toBeVisible();
    expect(screen.getByText('At most 300 cm', { selector: '[id$="-error"]' })).toBeVisible();
    expect(screen.getByText('At most 1 decimal in cm')).toBeInTheDocument();
    expect(screen.getByText('Must be more than 0')).toBeInTheDocument();
    // a change of the unit judges the same digits anew
    await user.click(screen.getByRole('radio', { name: 'mm' }));
    expect(screen.queryByText('At most 1 decimal in cm')).not.toBeInTheDocument();
    expect(sent()).toHaveLength(0);
  });

  it('shows the errors of the server at their fields', async () => {
    write = () =>
      problem(422, 'VALIDATION_FAILED', [
        { field: 'weightGrams', message: 'must be less than or equal to 1000000' },
      ]);
    const { user } = await openPack();
    await fillParcel(user);
    await user.click(confirmPacking());
    await screen.findByRole('alert', { name: 'The packing was not recorded' });
    expect(field(/^Weight/)).toHaveAccessibleDescription(/must be less than or equal/);
  });

  it('keeps the entries after a version conflict and records with the new version', async () => {
    write = () => {
      order = { ...order, version: 8 };
      write = accepted;
      return problem(409, 'CONCURRENT_MODIFICATION');
    };
    const { user } = await openPack();
    await fillParcel(user);
    await user.click(confirmPacking());
    expect(
      await screen.findByRole('alert', { name: 'The packing was not recorded' }),
    ).toHaveTextContent('Everything you entered is kept');
    expect(field(/^Weight/)).toHaveValue('1,25');
    await user.click(confirmPacking());
    await screen.findByText('FO-00000201 is packed.');
    expect(sent()[1]?.body).toMatchObject({ version: 8, weightGrams: 1250 });
    expect(sent()[1]?.key).not.toBe(sent()[0]?.key);
  });

  it('tells when somebody else has packed the order, with another parcel', async () => {
    write = () => {
      order = { ...PACKED, parcel: { ...PARCEL, weightGrams: 900 } };
      return problem(409, 'INVALID_STATE_TRANSITION');
    };
    const { user } = await openPack();
    await fillParcel(user);
    await user.click(confirmPacking());
    const panel = await screen.findByRole('alert', { name: 'Nothing to pack' });
    expect(panel).toHaveTextContent('This order is already packed.');
    expect(panel).toHaveTextContent('Recorded parcel: 900 g, 305 x 200 x 100 mm.');
    expect(panel).toHaveTextContent('This is not what you entered here.');
    expect(screen.queryByRole('button', { name: 'Confirm packing' })).not.toBeInTheDocument();
  });

  it.each<[OrderStatus, string]>([
    ['CANCELLED', 'This order was cancelled. Do not pack it.'],
    ['PICKING', 'This order is not picked yet.'],
  ])('does not offer the form for a %s order', async (status, text) => {
    order = { ...ORDER, status };
    open(`${DETAIL}/pack`);
    expect(await screen.findByRole('alert', { name: 'Nothing to pack' })).toHaveTextContent(text);
  });

  it('sends an unanswered confirmation again with the same key', async () => {
    write = () => {
      write = accepted;
      throw new TypeError('offline');
    };
    const { user } = await openPack();
    await fillParcel(user);
    await user.click(confirmPacking());
    await screen.findByRole('alert', {
      name: 'We could not confirm that the packing was recorded',
    });
    expect(field(/^Weight/)).toBeDisabled();
    await user.click(button('Send again'));
    await screen.findByText('FO-00000201 is packed.');
    expect(sent()[1]?.key).toBe(sent()[0]?.key);
    expect(sent()[1]?.body).toEqual(sent()[0]?.body);
  });

  it('asks before the measures are lost', async () => {
    const { user, router } = await openPack();
    await user.type(field(/^Weight/), '1');
    await user.click(screen.getByRole('link', { name: 'Back to the order' }));
    expect(await screen.findByRole('dialog', { name: 'Discard your changes?' })).toHaveTextContent(
      'this packing',
    );
    expect(router.state.location.pathname).toBe(`${DETAIL}/pack`);
  });
});

describe('shipping (UC-FULFILLMENT-012)', () => {
  it('shows the parcel and ships it with trimmed values and a key', async () => {
    const { router, user } = await openShip(['WAREHOUSE_MANAGER']);
    const parcel = screen.getByRole('table', { name: 'Parcel' });
    expect(parcel).toHaveTextContent('Ada Buyer');
    expect(parcel).toHaveTextContent('5 Elm Street');
    expect(parcel).toHaveTextContent('1,250 g, 305 x 200 x 100 mm');
    expect(screen.queryByText(/Return to the seller/)).not.toBeInTheDocument();
    await fillShipment(user);
    await user.click(confirmShipment());

    await screen.findByText('FO-00000201 is shipped.');
    expect(router.state.location.pathname).toBe(DETAIL);
    expect(sent()[0]?.path).toBe(`${API}/ship`);
    expect(sent()[0]?.key).toMatch(/^[0-9a-f-]{36}$/);
    expect(sent()[0]?.body).toEqual({ version: 6, carrier: 'DHL', trackingNumber: 'JD0140' });
  });

  it('never ships by the Enter of a scanner', async () => {
    const { user } = await openShip();
    const carrier = field(/^Carrier/);
    const tracking = field(/^Tracking number/);
    // a scan right after opening the page is a tracking number: the carrier is asked for
    expect(tracking).toHaveFocus();
    await user.keyboard('{Enter}');
    expect(tracking).toHaveFocus();
    await user.keyboard('AAA111{Enter}');
    expect(carrier).toHaveFocus();
    expect(screen.getByText('Enter the carrier')).toBeInTheDocument();

    // back from the carrier the number is kept, not selected to be replaced by the next key
    await user.keyboard('UPS{Enter}');
    expect(tracking).toHaveFocus();
    await user.keyboard('9');
    expect(tracking).toHaveValue('AAA1119');
    // after Enter in the number itself, a second scan replaces the first
    await user.keyboard('{Enter}BBB222{Enter}{Enter}');
    expect(tracking).toHaveValue('BBB222');

    // also when the number was selected before the carrier was corrected
    await user.click(carrier);
    await user.keyboard('{Enter}3');
    expect(tracking).toHaveValue('BBB2223');

    // focus on the button: the scan must not press it
    act(() => confirmShipment().focus());
    await user.keyboard('CCC333{Enter}');
    expect(tracking).toHaveValue('CCC333');
    expect(sent()).toHaveLength(0);
  });

  it('requires both values and at most 100 characters', async () => {
    const { user } = await openShip();
    await user.click(confirmShipment());
    expect(screen.getByText('Enter the carrier')).toBeInTheDocument();
    expect(screen.getByText('Enter the tracking number')).toBeInTheDocument();
    fireEvent.change(field(/^Carrier/), { target: { value: 'x'.repeat(101) } });
    fireEvent.change(field(/^Tracking number/), { target: { value: '   ' } });
    await user.click(confirmShipment());
    expect(screen.getByText('At most 100 characters')).toBeInTheDocument();
    expect(screen.getByText('Enter the tracking number')).toBeInTheDocument();
    expect(sent()).toHaveLength(0);
  });

  it('shows TRACKING_NUMBER_REQUIRED of the server', async () => {
    write = () =>
      problem(422, 'TRACKING_NUMBER_REQUIRED', [
        { field: 'trackingNumber', message: 'is required' },
      ]);
    const { user } = await openShip();
    await fillShipment(user);
    await user.click(confirmShipment());
    expect(
      await screen.findByRole('alert', { name: 'The shipment was not recorded' }),
    ).toHaveTextContent('Enter the tracking number.');
    expect(field(/^Tracking number/)).toHaveAccessibleDescription(/is required/);
  });

  it('warns that the values of a return are final', async () => {
    order = { ...PACKED, type: 'RETURN_TO_SELLER' };
    await openShip();
    expect(screen.getByRole('alert', { name: 'Return to the seller' })).toHaveTextContent(
      'The recipient is the seller.',
    );
  });

  it('shows what was recorded when somebody else has shipped the order', async () => {
    write = () => {
      order = { ...order, status: 'SHIPPED', carrier: 'UPS', trackingNumber: '1Z9', version: 7 };
      return problem(409, 'INVALID_STATE_TRANSITION');
    };
    const { user } = await openShip();
    await fillShipment(user);
    await user.click(confirmShipment());
    const panel = await screen.findByRole('alert', { name: 'Nothing to ship' });
    expect(panel).toHaveTextContent('Recorded: carrier UPS, tracking number 1Z9.');
    expect(panel).toHaveTextContent('This is not what you entered here.');
  });

  it('finds out that an unanswered shipment was recorded', async () => {
    write = (call) => {
      accepted(call);
      throw new TypeError('offline');
    };
    const { user } = await openShip();
    await fillShipment(user);
    await user.click(confirmShipment());
    const panel = await screen.findByRole('alert', { name: 'Nothing to ship' });
    expect(panel).toHaveTextContent('Recorded: carrier DHL, tracking number JD0140.');
    expect(panel).not.toHaveTextContent('not what you entered');
  });

  it('keeps the key through an unanswered attempt and an expired sign-in', async () => {
    write = () => {
      write = () => {
        write = accepted;
        return problem(401, 'UNAUTHENTICATED');
      };
      return problem(503, 'SERVICE_UNAVAILABLE');
    };
    const { user } = await openShip();
    await fillShipment(user);
    await user.click(confirmShipment());
    await user.click(await screen.findByRole('button', { name: 'Send again' }));
    await screen.findByText(/session has expired/);
    await user.click(button('Send again'));
    await screen.findByText('FO-00000201 is shipped.');
    expect(new Set(sent().map((call) => call.key)).size).toBe(1);
  });

  it('lets the entries be changed after an unanswered attempt', async () => {
    write = () => problem(503, 'SERVICE_UNAVAILABLE');
    const { user } = await openShip();
    await fillShipment(user);
    await user.click(confirmShipment());
    await user.click(await screen.findByRole('button', { name: 'Change my entries' }));
    expect(field(/^Carrier/)).toBeEnabled();
    expect(confirmShipment()).toBeEnabled();
    expect(sent()).toHaveLength(1);
  });

  it.each<[OrderStatus, string]>([
    ['CANCELLED', 'This order was cancelled. Do not hand the parcel to a carrier.'],
    ['PICKED', 'This order is not packed yet.'],
  ])('does not offer the form for a %s order', async (status, text) => {
    order = { ...ORDER, status };
    open(`${DETAIL}/ship`);
    expect(await screen.findByRole('alert', { name: 'Nothing to ship' })).toHaveTextContent(text);
  });

  it('shows why the order cannot be loaded', async () => {
    vi.stubGlobal('fetch', () =>
      Promise.resolve(
        new Response(JSON.stringify(problem(404, 'RESOURCE_NOT_FOUND').body), {
          status: 404,
          headers: { 'Content-Type': 'application/json' },
        }),
      ),
    );
    open(`${DETAIL}/ship`);
    expect(await screen.findByText(/We could not find/)).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Back to the order' })).toBeInTheDocument();
  });
});
