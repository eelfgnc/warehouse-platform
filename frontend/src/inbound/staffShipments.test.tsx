import { MantineProvider } from '@mantine/core';
import { Notifications } from '@mantine/notifications';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { render, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { useAuth } from 'react-oidc-context';
import { createMemoryRouter, RouterProvider } from 'react-router-dom';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { AppRoutes } from '../routes';
import { fakeAuth } from '../test/auth';
import { ID, RECEIVED, SELLER, SHIPMENT, WH } from '../test/staffShipment';
import { theme } from '../theme';
import type { StaffShipment, StaffShipmentSummary } from './types';

vi.mock('react-oidc-context', () => ({ useAuth: vi.fn(), hasAuthParams: () => false }));
// Mantine scrolls to the chosen option of a select, which jsdom does not implement.
Element.prototype.scrollIntoView ??= () => {};

const API = '/api/v1/ops/inbound-shipments';
const BASE = '/warehouse/inbound-shipments';

const SUMMARY: StaffShipmentSummary = {
  id: ID,
  shipmentNumber: 'IN-000101',
  sellerId: SELLER,
  warehouseId: WH,
  warehouseCode: 'WH1',
  status: 'SUBMITTED',
  expectedArrivalDate: '2026-12-28',
  lineCount: 2,
  totalExpectedQuantity: 1500,
  version: 1,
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
let shipment: StaffShipment;
let listReply: (call: Call) => Reply;
let detailReply: Reply | undefined;
/** Answers writing calls; may throw to lose the answer. */
let write: (call: Call) => Reply;

beforeEach(() => {
  calls.length = 0;
  shipment = SHIPMENT;
  listReply = () => paged([SUMMARY]);
  detailReply = undefined;
  write = () => {
    shipment = RECEIVED;
    return { body: RECEIVED };
  };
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
  if (call.path === API) return listReply(call);
  if (call.path === `${API}/${ID}`) return detailReply ?? { body: shipment };
  if (call.path === `/api/v1/sellers/${SELLER}`) {
    return { body: { id: SELLER, companyName: 'Acme Goods', provisioningStatus: 'SYNCED' } };
  }
  if (call.path === '/api/v1/warehouses') {
    return paged([{ id: WH, code: 'WH1', name: 'Main' }]);
  }
  return problem(404, 'RESOURCE_NOT_FOUND');
}

const sent = () => calls.filter((c) => c.method !== 'GET');
const lastList = () => calls.filter((c) => c.path === API).at(-1)?.search;

function open(path: string, roles: string[] = ['WAREHOUSE_WORKER']) {
  vi.mocked(useAuth).mockReturnValue(fakeAuth({ roles }));
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  // a data router, as in App.tsx: leaving a changed form is blocked by the router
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
  return router;
}

const button = (name: string | RegExp) => screen.findByRole('button', { name });
const quantity = (sku: string) =>
  screen.findByRole('textbox', { name: `Received quantity of ${sku}` });
const packageCount = () => screen.getByRole('textbox', { name: /Packages received/ });

async function count(mug: string, camera: string, packages: string) {
  await userEvent.type(await quantity('MUG-1'), mug);
  await userEvent.type(await quantity('CAM-1'), camera);
  await userEvent.type(packageCount(), packages);
}

describe('staff shipment list (UC-INBOUND-007)', () => {
  it('sorts by expected arrival and names seller and warehouse', async () => {
    open(BASE);
    expect(await screen.findByRole('link', { name: 'IN-000101' })).toHaveAttribute(
      'href',
      `${BASE}/${ID}`,
    );
    expect(await screen.findByText('Acme Goods')).toBeInTheDocument();
    expect(screen.getByText('Dec 28, 2026')).toBeInTheDocument();
    expect(screen.getByText('1,500')).toBeInTheDocument();
    expect(lastList()?.getAll('sort')).toEqual(['expectedArrivalDate,asc']);
  });

  it('never offers or asks for drafts and includes the picked end date', async () => {
    open(`${BASE}?status=DRAFT&status=SUBMITTED&arrivalFrom=2026-12-01&arrivalTo=2026-12-31`);
    await screen.findByRole('link', { name: 'IN-000101' });
    expect(lastList()?.getAll('status')).toEqual(['SUBMITTED']);
    expect(screen.queryByRole('checkbox', { name: 'Draft' })).not.toBeInTheDocument();
    expect(lastList()?.get('expectedArrivalFrom')).toBe('2026-12-01');
    expect(lastList()?.get('expectedArrivalTo')).toBe('2027-01-01');

    await userEvent.click(screen.getByRole('checkbox', { name: 'Received' }));
    await waitFor(() => expect(lastList()?.getAll('status')).toEqual(['SUBMITTED', 'RECEIVED']));
  });

  it('filters by number, warehouse and seller and clears the filters', async () => {
    listReply = (call) => paged(call.search.has('q') ? [] : [SUMMARY]);
    open(`${BASE}?sellerId=nonsense`);
    await screen.findByRole('link', { name: 'IN-000101' });
    expect(lastList()?.has('sellerId')).toBe(false);

    await userEvent.type(screen.getByLabelText('Seller ID'), `${SELLER}{Enter}`);
    await waitFor(() => expect(lastList()?.get('sellerId')).toBe(SELLER));
    await userEvent.click(screen.getByRole('combobox', { name: 'Warehouse' }));
    await userEvent.click(await screen.findByText('WH1 - Main', { selector: '[role="option"] *' }));
    await waitFor(() => expect(lastList()?.get('warehouseId')).toBe(WH));
    await userEvent.type(screen.getByLabelText('Search'), 'IN-0009{Enter}');
    expect(await screen.findByText('No shipments match the filters')).toBeInTheDocument();
    expect(lastList()?.get('q')).toBe('IN-0009');

    await userEvent.click(screen.getByRole('button', { name: 'Clear filters' }));
    expect(await screen.findByRole('link', { name: 'IN-000101' })).toBeInTheDocument();
    expect(lastList()?.has('warehouseId')).toBe(false);
  });

  it('shows the empty state and is linked from the warehouse area', async () => {
    listReply = () => paged([]);
    open('/warehouse');
    const links = await screen.findAllByRole('link', { name: 'Inbound shipments' });
    await userEvent.click(links.at(-1) as HTMLElement);
    expect(await screen.findByText('No inbound shipments')).toBeInTheDocument();
  });

  it('shows a friendly error with a retry', async () => {
    listReply = () => problem(503, 'SERVICE_UNAVAILABLE');
    open(BASE);
    expect(await screen.findByText(/temporarily unavailable/)).toBeInTheDocument();
    listReply = () => paged([SUMMARY]);
    await userEvent.click(screen.getByRole('button', { name: 'Try again' }));
    expect(await screen.findByRole('link', { name: 'IN-000101' })).toBeInTheDocument();
  });

  it('is not open to sellers', async () => {
    open(BASE, ['SELLER']);
    expect(await screen.findByRole('heading', { name: /access|forbidden|allowed/i })).toBeVisible();
    expect(calls).toHaveLength(0);
  });
});

describe('staff shipment detail (UC-INBOUND-007)', () => {
  it.each([
    ['WAREHOUSE_WORKER', true, false],
    ['WAREHOUSE_MANAGER', true, true],
    ['ADMIN', false, true],
  ])('offers %s the actions of the role', async (role, receive, cancel) => {
    open(`${BASE}/${ID}`, [role]);
    expect(await screen.findByRole('heading', { name: 'IN-000101' })).toBeInTheDocument();
    expect(await screen.findByRole('link', { name: 'Acme Goods' })).toHaveAttribute(
      'href',
      `/warehouse/sellers/${SELLER}`,
    );
    expect(screen.getByText('WH1 - Main')).toBeInTheDocument();
    expect(screen.queryByRole('link', { name: 'Receive' }) !== null).toBe(receive);
    expect(screen.queryByRole('button', { name: 'Cancel shipment' }) !== null).toBe(cancel);
  });

  it('shows the receipt, the cancellation and the staff note, without actions', async () => {
    shipment = {
      ...RECEIVED,
      status: 'CANCELLED',
      quarantineLocationId: 'q-1',
      quarantineLocationCode: 'Q-01',
      cancelledAt: '2026-12-24T10:00:00.000Z',
      cancelledByUserId: 'u-8',
      cancelledFromStatus: 'SUBMITTED',
      cancelReasonCode: 'NOT_ARRIVED',
      cancelNote: 'Carrier lost it',
    };
    open(`${BASE}/${ID}`, ['WAREHOUSE_MANAGER']);
    expect(await screen.findByText('Carrier lost it')).toBeInTheDocument();
    expect(screen.getByText('Not arrived')).toBeInTheDocument();
    expect(screen.getByText(/by user u-7/)).toBeInTheDocument();
    expect(screen.getByText('Q-01')).toBeInTheDocument();
    expect(screen.queryByRole('link', { name: 'Receive' })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Cancel shipment' })).not.toBeInTheDocument();
  });

  it('shows the not found message for a draft or foreign shipment', async () => {
    detailReply = problem(404, 'RESOURCE_NOT_FOUND');
    open(`${BASE}/${ID}`);
    expect(await screen.findByText(/could not find/)).toBeInTheDocument();
    detailReply = undefined;
    await userEvent.click(screen.getByRole('button', { name: 'Try again' }));
    expect(await screen.findByRole('heading', { name: 'IN-000101' })).toBeInTheDocument();
  });
});

describe('record a receipt (UC-INBOUND-008)', () => {
  const PAGE = `${BASE}/${ID}/receive`;

  it('sends counts, packages and flags with a key and shows the received shipment', async () => {
    const router = open(PAGE);
    await count('97', '6', '1');
    expect(screen.getByText('3 short')).toBeInTheDocument();
    expect(screen.getByText('1 extra')).toBeInTheDocument();
    const second = screen.getByRole('group', { name: 'Package 2' });
    await userEvent.click(within(second).getByRole('checkbox', { name: 'Not arrived' }));
    await userEvent.click(within(second).getByRole('checkbox', { name: 'Damaged packaging' }));
    await userEvent.click(await button('Confirm receipt'));

    expect(await screen.findByText('IN-000101 was received.')).toBeInTheDocument();
    expect(router.state.location.pathname).toBe(`${BASE}/${ID}`);
    expect(sent()).toHaveLength(1);
    expect(sent()[0]?.path).toBe(`${API}/${ID}/receive`);
    expect(sent()[0]?.key).toMatch(/^[0-9a-f-]{36}$/);
    expect(sent()[0]?.body).toEqual({
      version: 1,
      lines: [
        { lineId: 'l-1', receivedQuantity: 97 },
        { lineId: 'l-2', receivedQuantity: 6 },
      ],
      packagesReceivedCount: 1,
      packageFlags: [{ packageId: 'k-2', flags: ['NOT_ARRIVED', 'DAMAGED_PACKAGING'] }],
    });
  });

  it('wants every count and at most 2,000 serialized units, and ignores Enter', async () => {
    open(PAGE);
    await userEvent.type(await quantity('CAM-1'), '2001{Enter}');
    expect(screen.queryByText(/Enter the count/)).not.toBeInTheDocument();
    await userEvent.click(await button('Confirm receipt'));
    expect(await screen.findByText('At most 2,000 serialized units')).toBeInTheDocument();
    expect(screen.getAllByText('Enter the count (0 if nothing arrived)')).toHaveLength(2);
    expect(sent()).toHaveLength(0);
  });

  it('repeats a lost request with the same key, changed counts with a new one', async () => {
    write = () => {
      throw new TypeError('lost');
    };
    open(PAGE);
    await count('0', '0', '0');
    await userEvent.click(await button('Confirm receipt'));
    expect(await screen.findByRole('alert')).toHaveTextContent(
      'We could not confirm that the receipt was recorded',
    );
    await userEvent.click(await button('Confirm receipt'));
    await waitFor(() => expect(sent()).toHaveLength(2));
    expect(sent()[1]?.key).toBe(sent()[0]?.key);
    await userEvent.type(await quantity('MUG-1'), '{Backspace}5');
    await userEvent.click(await button('Confirm receipt'));
    await waitFor(() => expect(sent()).toHaveLength(3));
    expect(sent()[2]?.key).not.toBe(sent()[0]?.key);
  });

  it('records 5,000 serialized units and refuses 5,001 with what to do (TL-12a)', async () => {
    const camera = SHIPMENT.lines[1] as StaffShipment['lines'][number];
    shipment = {
      ...SHIPMENT,
      lines: [
        SHIPMENT.lines[0] as StaffShipment['lines'][number],
        camera,
        { ...camera, id: 'l-3', lineNo: 3, sku: 'CAM-2' },
        { ...camera, id: 'l-4', lineNo: 4, sku: 'CAM-3' },
      ],
    };
    open(PAGE);
    // the quantity line does not count
    await count('9000', '2000', '2');
    await userEvent.type(await quantity('CAM-2'), '2000');
    await userEvent.type(await quantity('CAM-3'), '1001');
    expect(screen.getByText(/add up to 5,001\./)).toBeInTheDocument();
    expect(screen.queryByRole('alert')).not.toBeInTheDocument();
    await userEvent.click(await button('Confirm receipt'));
    expect(screen.getByRole('alert')).toHaveTextContent(
      /at most 5,000 .* add up to 5,001\. .*cannot be recorded like this.*Inform a manager\./,
    );
    expect(sent()).toHaveLength(0);

    await userEvent.type(await quantity('CAM-3'), '{Backspace}0');
    expect(screen.getByText(/5,000 of at most 5,000\./)).toBeInTheDocument();
    await userEvent.click(await button('Confirm receipt'));
    await waitFor(() => expect(sent()).toHaveLength(1));
  }, 20000);

  it.each([
    ['TOO_MANY_UNITS', 'Inform a manager.'],
    ['REQUIRED', 'Every line is needed.'],
  ])('shows the server error %s on lines without the field name', async (code, message) => {
    write = () =>
      problem(422, 'VALIDATION_FAILED', [
        { field: 'lines', code, message: 'Every line is needed.' },
      ]);
    open(PAGE);
    await count('1', '1', '1');
    await userEvent.click(await button('Confirm receipt'));
    const alert = await screen.findByRole('alert');
    expect(alert).toHaveTextContent(message);
    expect(alert).not.toHaveTextContent('lines:');
  });

  it('puts server errors on the fields', async () => {
    write = () =>
      problem(422, 'TOO_MANY_UNITS', [
        { field: 'lines[1].receivedQuantity', message: 'Too many for this line.' },
      ]);
    open(PAGE);
    await count('1', '1', '1');
    await userEvent.click(await button('Confirm receipt'));
    expect(await screen.findByText('Too many for this line.')).toBeInTheDocument();
    expect(screen.getByRole('alert')).toHaveTextContent('at most 2,000 units');
  });

  it('tells that someone else has received or cancelled the shipment meanwhile', async () => {
    write = () => {
      shipment = { ...SHIPMENT, status: 'CANCELLED', version: 2 };
      return problem(409, 'INVALID_STATE_TRANSITION');
    };
    open(PAGE);
    await count('1', '1', '1');
    await userEvent.click(await button('Confirm receipt'));
    expect(await screen.findByText('Nothing to receive')).toBeInTheDocument();
    expect(await button('Confirm receipt')).toBeDisabled();
    expect(screen.getByRole('link', { name: 'Open the shipment' })).toBeInTheDocument();
  });

  it('loads a changed shipment again only on request', async () => {
    write = () => {
      shipment = { ...SHIPMENT, version: 5 };
      return problem(409, 'CONCURRENT_MODIFICATION');
    };
    open(PAGE);
    await count('1', '1', '1');
    await userEvent.click(await button('Confirm receipt'));
    await userEvent.click(await button('Load the current shipment'));
    expect(await quantity('MUG-1')).toHaveValue('');
    write = () => ({ body: RECEIVED });
    await count('1', '1', '1');
    await userEvent.click(await button('Confirm receipt'));
    await waitFor(() => expect(sent()).toHaveLength(2));
    expect(sent()[1]?.body).toMatchObject({ version: 5 });
  });

  it('asks before typed counts are lost', async () => {
    const router = open(PAGE);
    await userEvent.type(await quantity('MUG-1'), '4');
    await userEvent.click(screen.getByRole('link', { name: 'Cancel' }));
    await userEvent.click(await button('Keep editing'));
    expect(router.state.location.pathname).toBe(PAGE);
    await userEvent.click(screen.getByRole('link', { name: 'Cancel' }));
    await userEvent.click(await button('Discard changes'));
    await waitFor(() => expect(router.state.location.pathname).toBe(`${BASE}/${ID}`));
  });

  it('offers no form for a shipment that is received already', async () => {
    shipment = RECEIVED;
    open(PAGE);
    expect(await screen.findByText('Nothing to receive')).toBeInTheDocument();
    expect(await button('Confirm receipt')).toBeDisabled();
  });

  it('shows the error state if the shipment cannot be read', async () => {
    detailReply = problem(404, 'RESOURCE_NOT_FOUND');
    open(PAGE);
    expect(await screen.findByText(/could not find/)).toBeInTheDocument();
  });

  it('is closed to an admin', async () => {
    open(PAGE, ['ADMIN']);
    expect(await screen.findByRole('heading', { name: /access|forbidden|allowed/i })).toBeVisible();
    expect(calls).toHaveLength(0);
  });
});

describe('cancel as staff (UC-INBOUND-005)', () => {
  const cancelled: StaffShipment = { ...SHIPMENT, status: 'CANCELLED', version: 2 };

  async function openDialog() {
    open(`${BASE}/${ID}`, ['WAREHOUSE_MANAGER']);
    await userEvent.click(await button('Cancel shipment'));
    return screen.findByRole('dialog');
  }

  it('needs a reason and sends it with the staff note', async () => {
    write = () => {
      shipment = cancelled;
      return { body: cancelled };
    };
    const dialog = within(await openDialog());
    await userEvent.click(dialog.getByRole('button', { name: 'Confirm cancellation' }));
    expect(dialog.getByText('Select a reason')).toBeInTheDocument();
    expect(sent()).toHaveLength(0);

    await userEvent.click(dialog.getByRole('radio', { name: 'Not arrived' }));
    await userEvent.type(dialog.getByRole('textbox', { name: 'Staff note' }), ' lost ');
    await userEvent.click(dialog.getByRole('button', { name: 'Confirm cancellation' }));
    expect(await screen.findByText('IN-000101 was cancelled.')).toBeInTheDocument();
    expect(sent()[0]?.path).toBe(`${API}/${ID}/cancel`);
    expect(sent()[0]?.body).toEqual({ version: 1, reasonCode: 'NOT_ARRIVED', note: 'lost' });
    expect(screen.queryByRole('button', { name: 'Cancel shipment' })).not.toBeInTheDocument();
  });

  it('explains a conflict when the shipment was received meanwhile', async () => {
    write = () => {
      shipment = RECEIVED;
      return problem(409, 'INVALID_STATE_TRANSITION');
    };
    const dialog = within(await openDialog());
    await userEvent.click(dialog.getByRole('radio', { name: 'Other reason' }));
    await userEvent.click(dialog.getByRole('button', { name: 'Confirm cancellation' }));
    expect(await dialog.findByText(/not possible in the current state/)).toBeInTheDocument();
    expect(await dialog.findByText(/changed in the meantime. Close/)).toBeInTheDocument();
    expect(dialog.getByRole('button', { name: 'Confirm cancellation' })).toBeDisabled();
  });

  it('notices a cancellation whose answer was lost', async () => {
    write = () => {
      shipment = cancelled;
      throw new TypeError('lost');
    };
    const dialog = within(await openDialog());
    await userEvent.click(dialog.getByRole('radio', { name: 'Damaged in transit' }));
    await userEvent.click(dialog.getByRole('button', { name: 'Confirm cancellation' }));
    expect(await dialog.findByText(/There is nothing left to do/)).toBeInTheDocument();
  });
});
