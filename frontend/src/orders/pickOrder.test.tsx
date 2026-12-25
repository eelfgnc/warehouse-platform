import { MantineProvider } from '@mantine/core';
import { Notifications, notifications } from '@mantine/notifications';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { act, render, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { useAuth } from 'react-oidc-context';
import { createMemoryRouter, RouterProvider } from 'react-router-dom';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { AppRoutes } from '../routes';
import { fakeAuth } from '../test/auth';
import { theme } from '../theme';
import type { PickInput, StaffOrder } from './staffTypes';
import type { OrderStatus } from './types';

vi.mock('react-oidc-context', () => ({ useAuth: vi.fn(), hasAuthParams: () => false }));

const ID = '0198c0de-0000-7000-8000-000000000201';
const API = `/api/v1/ops/fulfillment-orders/${ID}`;
const DETAIL = `/warehouse/orders/${ID}`;

const unit = (n: number) => ({ unitId: `u-${n}`, barcode: `IU-${n}` });

/** A-2 comes before A-10, so the request lists the cameras first. */
const ORDER: StaffOrder = {
  id: ID,
  orderNumber: 'FO-00000201',
  type: 'STANDARD',
  status: 'READY_FOR_PICKING',
  sellerId: '0198c0de-0000-7000-8000-000000000301',
  warehouseId: '0198c0de-0000-7000-8000-000000000401',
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
      quantity: 2,
    },
  ],
  pickList: [
    {
      allocationId: 'a-mug',
      productId: 'p-1',
      sku: 'MUG-1',
      locationId: 'loc-10',
      locationCode: 'A-10',
      quantity: 2,
      units: [],
    },
    {
      allocationId: 'a-cam',
      productId: 'p-2',
      sku: 'CAM-1',
      locationId: 'loc-2',
      locationCode: 'A-2',
      quantity: 2,
      units: [unit(1), { ...unit(2), manufacturerSerial: 'SN-9' }],
    },
  ],
  packingAttachmentIds: [],
  createdAt: '2026-12-01T10:00:00.000Z',
  updatedAt: '2026-12-02T10:00:00.000Z',
  version: 3,
};

interface Call {
  method: string;
  path: string;
  body: unknown;
  key: string | null;
}
type Reply = { status?: number; body: unknown };
const problem = (status: number, code: string, errors?: [string, string, string?][]): Reply => ({
  status,
  body: {
    status,
    code,
    title: code,
    errors: errors?.map(([field, errorCode, message]) => ({ field, code: errorCode, message })),
  },
});

const calls: Call[] = [];
let order: StaffOrder;
/** Answers the pick; may throw to lose the answer. */
let write: (call: Call) => Reply | Promise<Reply>;

const picked = (): Reply => {
  order = { ...order, status: 'PICKED', version: order.version + 1 };
  return { body: order };
};

beforeEach(() => {
  calls.length = 0;
  order = ORDER;
  write = picked;
  act(() => notifications.clean());
  vi.stubGlobal('fetch', async (request: Request) => {
    const url = new URL(request.url);
    const text = await request.text();
    const call: Call = {
      method: request.method,
      path: url.pathname,
      body: text ? JSON.parse(text) : undefined,
      key: request.headers.get('Idempotency-Key'),
    };
    calls.push(call);
    const reply = await answer(call);
    return new Response(JSON.stringify(reply.body), {
      status: reply.status ?? 200,
      headers: { 'Content-Type': 'application/json' },
    });
  });
});

function answer(call: Call): Reply | Promise<Reply> {
  if (call.method !== 'GET') return write(call);
  if (call.path === API) return { body: order };
  if (call.path === '/api/v1/products/p-1') return { body: { id: 'p-1', barcode: '4006381' } };
  if (call.path === '/api/v1/products/p-2') return { body: { id: 'p-2' } };
  return problem(404, 'RESOURCE_NOT_FOUND');
}

const sent = () => calls.filter((c) => c.method !== 'GET');
const body = (index: number) => sent()[index]?.body as PickInput;

function open(path = `${DETAIL}/pick`, roles: string[] = ['WAREHOUSE_WORKER']) {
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

const scanField = () => screen.findByRole('textbox', { name: 'Scan a unit barcode' });
const cameras = () => screen.getByRole('group', { name: 'A-2 CAM-1' });
const mugs = () => screen.getByRole('group', { name: 'A-10 MUG-1' });
const quantity = () => screen.getByRole('textbox', { name: 'Quantity taken for A-10 MUG-1' });
const confirm = () => screen.getByRole('button', { name: 'Confirm pick' });

/** As a scanner does: the characters and Enter, into whatever has the focus. */
const scan = (user: ReturnType<typeof userEvent.setup>, ...codes: string[]) =>
  user.keyboard(codes.map((code) => `${code}{Enter}`).join(''));

async function pickAll() {
  const view = open();
  await waitFor(async () => expect(await scanField()).toHaveFocus());
  await scan(view.user, 'IU-2', 'IU-1');
  await view.user.type(quantity(), '2');
  return view;
}

describe('picking (UC-FULFILLMENT-010)', () => {
  it.each<[string, OrderStatus, boolean]>([
    ['WAREHOUSE_WORKER', 'READY_FOR_PICKING', true],
    ['WAREHOUSE_MANAGER', 'PICKING', true],
    ['WAREHOUSE_WORKER', 'PICKED', false],
    ['WAREHOUSE_WORKER', 'CANCELLED', false],
    ['ADMIN', 'READY_FOR_PICKING', false],
  ])('offers %s the pick of a %s order: %s', async (role, status, offered) => {
    order = { ...ORDER, status };
    open(DETAIL, [role]);
    await screen.findByRole('heading', { name: ORDER.orderNumber });
    expect(screen.queryByRole('link', { name: 'Pick this order' }) !== null).toBe(offered);
  });

  it('is closed to an admin', async () => {
    open(`${DETAIL}/pick`, ['ADMIN']);
    expect(await screen.findByRole('heading', { name: /access|forbidden|allowed/i })).toBeVisible();
    expect(calls).toHaveLength(0);
  });

  it('lists the lines by location', async () => {
    open();
    await scanField();
    const groups = screen.getAllByRole('group', { name: /^A-/ });
    expect(groups.map((g) => g.getAttribute('aria-label'))).toEqual(['A-2 CAM-1', 'A-10 MUG-1']);
    expect(await within(mugs()).findByText(/4006381/)).toBeInTheDocument();
    expect(within(cameras()).getByText('IU-2 (serial SN-9)')).toBeInTheDocument();
  });

  it('confirms with scans and the keyboard only', async () => {
    const { router, user } = open();
    await waitFor(async () => expect(await scanField()).toHaveFocus());
    await scan(user, '  IU-2 ', 'IU-1');
    expect(screen.getByText('IU-1 taken: A-2 CAM-1, 2 of 2.')).toBeInTheDocument();
    expect(await scanField()).toHaveFocus();
    await user.tab();
    await user.click(quantity());
    await scan(user, '2');
    // nothing was sent by Enter, and the focus is back where the next scan belongs
    expect(sent()).toHaveLength(0);
    expect(await scanField()).toHaveFocus();
    await user.click(confirm());

    await screen.findByText('FO-00000201 is picked.');
    expect(router.state.location.pathname).toBe(DETAIL);
    expect(sent()[0]?.path).toBe(`${API}/pick`);
    expect(sent()[0]?.key).toMatch(/^[0-9a-f-]{36}$/);
    expect(body(0)).toEqual({
      version: 3,
      allocations: [
        { allocationId: 'a-cam', quantity: 2, barcodes: ['IU-2', 'IU-1'] },
        { allocationId: 'a-mug', quantity: 2, barcodes: [] },
      ],
    });
  });

  it('notices a wrong scan at once and takes a scan after a tap elsewhere', async () => {
    const { user } = open();
    await waitFor(async () => expect(await scanField()).toHaveFocus());
    await scan(user, 'IU-9');
    expect(screen.getByRole('alert', { name: 'Not taken' })).toHaveTextContent(
      'IU-9 is not a unit barcode of this pick list.',
    );
    expect(await scanField()).toHaveValue('');
    await scan(user, 'iu-1');
    expect(screen.getByRole('alert', { name: 'Not taken' })).toHaveTextContent('iu-1 is not');
    await scan(user, 'IU-1', 'IU-1');
    expect(screen.getByRole('alert', { name: 'Not taken' })).toHaveTextContent(
      'IU-1 is already scanned.',
    );

    // focus on a button: the scan must not press it
    act(() => screen.getByRole('button', { name: 'Took all 2 for A-10 MUG-1' }).focus());
    await scan(user, 'IU-2');
    expect(within(cameras()).getByText('2 of 2 units scanned')).toBeInTheDocument();
    expect(quantity()).toHaveValue('');

    await user.click(screen.getByRole('button', { name: 'Remove IU-2' }));
    expect(within(cameras()).getByText('1 of 2 units scanned')).toBeInTheDocument();
    expect(await scanField()).toHaveFocus();
  });

  it('takes a unit scanned into a quantity field as a unit and refuses a wrong quantity', async () => {
    const { user } = open();
    await scanField();
    await user.click(quantity());
    await scan(user, 'IU-1');
    expect(quantity()).toHaveValue('');
    expect(within(cameras()).getByText('1 of 2 units scanned')).toBeInTheDocument();

    await user.click(quantity());
    await scan(user, '1');
    expect(within(mugs()).getByText(/Exactly 2 must be picked/)).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Took all 2 for A-10 MUG-1' }));
    expect(quantity()).toHaveValue('2');
    expect(within(mugs()).getByText('Complete')).toBeInTheDocument();
  });

  it('does not send an incomplete pick and says which lines are open', async () => {
    const { user } = open();
    await scanField();
    await user.type(await scanField(), 'IU-1');
    await user.click(confirm());
    expect(
      await screen.findByRole('alert', { name: 'The pick is not complete' }),
    ).toHaveTextContent('Check A-2 CAM-1, A-10 MUG-1.');
    expect(within(cameras()).getByText('2 of 2 units not scanned yet')).toBeInTheDocument();
    expect(screen.getByText('Press Enter to take this barcode, or clear the field')).toBeVisible();
    expect(sent()).toHaveLength(0);
  });

  it('tells what to do about missing goods', async () => {
    open();
    await scanField();
    expect(screen.getByRole('alert', { name: 'Goods missing or damaged?' })).toHaveTextContent(
      'Tell a warehouse manager, who cancels the order.',
    );
  });

  it('sends a manager to the order to cancel it', async () => {
    open(`${DETAIL}/pick`, ['WAREHOUSE_MANAGER']);
    await scanField();
    expect(screen.getByRole('link', { name: 'Open the order to cancel it' })).toHaveAttribute(
      'href',
      DETAIL,
    );
  });

  it('does not promise a cancellation for a return to the seller', async () => {
    order = { ...ORDER, type: 'RETURN_TO_SELLER' };
    open();
    await scanField();
    const alert = screen.getByRole('alert', { name: 'Goods missing or damaged?' });
    expect(alert).toHaveTextContent('Tell a warehouse manager.');
    expect(alert).not.toHaveTextContent('cancel');
  });

  it('shows every difference of PICK_MISMATCH at its line and keeps the scans', async () => {
    write = () =>
      problem(422, 'PICK_MISMATCH', [
        ['allocations[1].quantity', 'QUANTITY_MISMATCH'],
        ['allocations[0].barcodes[1]', 'UNEXPECTED_BARCODE'],
        ['allocations[0].barcodes', 'MISSING_BARCODE', 'the unit IU-1 was not scanned'],
        ['allocations', 'MISSING_ALLOCATION', 'allocation a-gone (X at B-1) is missing'],
      ]);
    const { user } = await pickAll();
    await user.click(confirm());
    const summary = await screen.findByRole('alert', { name: 'The pick was not recorded' });
    expect(summary).toHaveTextContent('The picked item or quantity does not match the order.');
    expect(summary).toHaveTextContent('allocation a-gone (X at B-1) is missing');
    expect(summary).toHaveTextContent('Check A-2 CAM-1, A-10 MUG-1.');
    expect(mugs()).toHaveAttribute('aria-invalid', 'true');
    expect(within(mugs()).getByRole('alert')).toHaveTextContent('take exactly 2 from A-10');
    // barcodes[1] of the request is the second scan
    expect(within(cameras()).getByRole('alert')).toHaveTextContent(
      'IU-1 is not one of the units to pick.',
    );
    expect(within(cameras()).getByRole('alert')).toHaveTextContent('IU-1 is not scanned yet.');
    expect(quantity()).toHaveValue('2');

    await user.click(screen.getByRole('button', { name: 'Remove IU-1' }));
    expect(within(cameras()).queryByRole('alert')).not.toBeInTheDocument();
    expect(within(mugs()).getByRole('alert')).toBeInTheDocument();
  });

  it.each([
    ['UNKNOWN_ALLOCATION', 'allocationId', 'no longer on the pick list'],
    ['DUPLICATE_ALLOCATION', 'allocationId', 'sent twice'],
    ['BARCODES_NOT_ALLOWED', 'barcodes', 'without unit barcodes'],
    ['BARCODE_OF_OTHER_ALLOCATION', 'barcodes[0]', 'belongs to another line'],
    ['DUPLICATE_BARCODE', 'barcodes[0]', 'entered twice'],
  ])('words %s for the worker', async (code, field, text) => {
    write = () => problem(422, 'PICK_MISMATCH', [[`allocations[0].${field}`, code]]);
    const { user } = await pickAll();
    await user.click(confirm());
    await screen.findByRole('alert', { name: 'The pick was not recorded' });
    expect(within(cameras()).getByRole('alert')).toHaveTextContent(text);
  });

  it('keeps the scans after a version conflict and confirms with the new version', async () => {
    write = () => {
      order = { ...order, status: 'PICKING', version: 4 };
      write = picked;
      return problem(409, 'CONCURRENT_MODIFICATION');
    };
    const { user } = await pickAll();
    await user.click(confirm());
    expect(
      await screen.findByRole('alert', { name: 'The pick was not recorded' }),
    ).toHaveTextContent('Everything you entered is kept');
    expect(within(cameras()).getByText('2 of 2 units scanned')).toBeInTheDocument();
    expect(quantity()).toHaveValue('2');

    await user.click(confirm());
    await screen.findByText('FO-00000201 is picked.');
    expect(body(1).version).toBe(4);
    expect(body(1).allocations).toEqual(body(0).allocations);
    expect(sent()[1]?.key).not.toBe(sent()[0]?.key);
  });

  it('sends an unanswered confirmation again with the same key', async () => {
    write = () => {
      write = picked;
      throw new TypeError('offline');
    };
    const { user } = await pickAll();
    await user.click(confirm());
    await screen.findByRole('alert', { name: 'We could not confirm that the pick was recorded' });
    expect(quantity()).toBeDisabled();
    // a scan now is refused, not lost silently
    await user.click(await scanField());
    await scan(user, 'IU-1');
    expect(screen.getByRole('alert', { name: 'Not taken' })).toHaveTextContent('cannot be changed');

    await user.click(screen.getByRole('button', { name: 'Send again' }));
    await screen.findByText('FO-00000201 is picked.');
    expect(sent()[1]?.key).toBe(sent()[0]?.key);
    expect(sent()[1]?.body).toEqual(sent()[0]?.body);
  });

  it('lets the entries be changed after an unanswered confirmation', async () => {
    write = () => problem(503, 'SERVICE_UNAVAILABLE');
    const { user } = await pickAll();
    await user.click(confirm());
    await user.click(await screen.findByRole('button', { name: 'Change my entries' }));
    expect(quantity()).toBeEnabled();
    expect(quantity()).toHaveValue('2');
    expect(confirm()).toBeEnabled();
  });

  it('stops when the order was cancelled in the meantime', async () => {
    write = () => {
      order = { ...order, status: 'CANCELLED', version: 4 };
      return problem(409, 'INVALID_STATE_TRANSITION');
    };
    const { user, router } = await pickAll();
    await user.click(confirm());
    expect(await screen.findByRole('alert', { name: 'Nothing to pick' })).toHaveTextContent(
      'This order was cancelled.',
    );
    expect(confirm()).toBeDisabled();
    await user.click(screen.getByRole('link', { name: 'Open the order' }));
    await waitFor(() => expect(router.state.location.pathname).toBe(DETAIL));
  });

  it('keeps the scans when the order is read again', async () => {
    const { client } = await pickAll();
    order = { ...order, status: 'PICKING', version: 4 };
    await act(() => client.refetchQueries());
    expect(within(cameras()).getByText('2 of 2 units scanned')).toBeInTheDocument();
    expect(quantity()).toHaveValue('2');
  });

  it('asks before the scans are lost', async () => {
    const { user, router } = await pickAll();
    await user.click(screen.getByRole('link', { name: 'Back to the order' }));
    expect(await screen.findByRole('dialog', { name: 'Discard your changes?' })).toHaveTextContent(
      'this pick',
    );
    expect(router.state.location.pathname).toBe(`${DETAIL}/pick`);
  });

  it('shows why the order cannot be loaded', async () => {
    order = undefined as unknown as StaffOrder;
    vi.stubGlobal('fetch', () =>
      Promise.resolve(
        new Response(JSON.stringify(problem(404, 'RESOURCE_NOT_FOUND').body), {
          status: 404,
          headers: { 'Content-Type': 'application/json' },
        }),
      ),
    );
    open();
    expect(await screen.findByText(/We could not find/)).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Back to the order' })).toBeInTheDocument();
  });
});
