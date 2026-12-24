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
import { ID, RECEIVED, WH } from '../test/staffShipment';
import { theme } from '../theme';
import type { StaffShipment, StaffShipmentUnit } from './types';

vi.mock('react-oidc-context', () => ({ useAuth: vi.fn(), hasAuthParams: () => false }));
// Mantine scrolls to the chosen option of a select, which jsdom does not implement.
Element.prototype.scrollIntoView ??= () => {};

const API = `/api/v1/ops/inbound-shipments/${ID}`;
const BASE = `/warehouse/inbound-shipments/${ID}`;
const PAGE = `${BASE}/inspect`;

/** 3 mugs (by quantity) and 3 cameras (serialized) were received. */
const SHIPMENT = RECEIVED;

const unit = (index: number, extra: Partial<StaffShipmentUnit>): StaffShipmentUnit => ({
  index,
  unitId: `u-${index}`,
  barcode: `IU000000000${index + 1}`,
  outcome: 'ACCEPTED',
  placed: false,
  ...extra,
});

const INSPECTED: StaffShipment = {
  ...SHIPMENT,
  status: 'INSPECTED',
  version: 3,
  lines: SHIPMENT.lines.map((line) =>
    line.trackingMode === 'SERIALIZED'
      ? {
          ...line,
          acceptedQuantity: 2,
          rejectedQuantity: 1,
          // out of order on purpose: the list follows `index`
          units: [
            unit(2, { manufacturerSerial: 'S2' }),
            unit(0, { manufacturerSerial: 'S1' }),
            unit(1, { outcome: 'REJECTED', reasonCode: 'DAMAGED' }),
          ],
        }
      : { ...line, acceptedQuantity: 3, rejectedQuantity: 0 },
  ),
};

const location = (id: string, code: string) => ({
  id,
  warehouseId: WH,
  code,
  type: 'QUARANTINE',
  active: true,
  version: 0,
});

interface Call {
  method: string;
  path: string;
  search: URLSearchParams;
  body: unknown;
  key: string | null;
}
type Reply = { status?: number; body: unknown };
const problem = (status: number, code: string, errors?: [string, string][]): Reply => ({
  status,
  body: {
    status,
    code,
    title: code,
    errors: errors?.map(([field, message]) => ({ field, code, message })),
  },
});

const calls: Call[] = [];
let shipment: StaffShipment;
let locations: object[];
let locationReply: Reply | undefined;
/** Answers the inspection; may throw to lose the answer. */
let write: () => Reply;

beforeEach(() => {
  calls.length = 0;
  shipment = SHIPMENT;
  locations = [location('q-1', 'Q-01'), location('q-2', 'Q-02')];
  locationReply = undefined;
  write = () => {
    shipment = INSPECTED;
    return { body: INSPECTED };
  };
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
  if (call.method !== 'GET') return write();
  if (call.path === API) return { body: shipment };
  if (call.path === '/api/v1/locations') {
    const page = { number: 0, size: 100, totalElements: locations.length, totalPages: 1 };
    return locationReply ?? { body: { content: locations, page } };
  }
  return problem(404, 'RESOURCE_NOT_FOUND');
}

const sent = () => calls.filter((c) => c.method !== 'GET');

function open(path = PAGE, roles: string[] = ['WAREHOUSE_WORKER']) {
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
  return router;
}

const mug = () => screen.findByRole('group', { name: 'Line 1: MUG-1 - Coffee Mug' });
const camera = () => screen.findByRole('group', { name: 'Line 2: CAM-1 - Camera' });
const confirm = () => userEvent.click(screen.getByRole('button', { name: 'Confirm inspection' }));

async function quantities(line: HTMLElement, accepted: string, rejected: string) {
  const acceptedField = within(line).getByRole('textbox', { name: /^Accepted/ });
  const rejectedField = within(line).getByRole('textbox', { name: /^Rejected/ });
  await userEvent.clear(acceptedField);
  if (accepted) await userEvent.type(acceptedField, accepted);
  await userEvent.clear(rejectedField);
  if (rejected) await userEvent.type(rejectedField, rejected);
}

const reason = async (line: HTMLElement, label: string, quantity: string) =>
  userEvent.type(within(line).getByRole('textbox', { name: label }), quantity);

async function choose(select: HTMLElement, option: string) {
  await userEvent.click(select);
  await userEvent.click(await screen.findByRole('option', { name: option }));
}

const quarantine = () => screen.findByRole('combobox', { name: /Quarantine location/ });

/** All mugs accepted, one camera of three rejected as damaged. */
async function oneDamagedCamera() {
  await quantities(await mug(), '3', '0');
  const line = await camera();
  await quantities(line, '2', '1');
  await reason(line, 'Damaged', '1');
  return line;
}

describe('start an inspection (UC-INBOUND-009)', () => {
  it.each([
    ['WAREHOUSE_WORKER', true],
    ['WAREHOUSE_MANAGER', true],
    ['ADMIN', false],
  ])('offers %s the inspection of a received shipment: %s', async (role, offered) => {
    open(BASE, [role]);
    await screen.findByRole('heading', { name: 'IN-000101' });
    expect(screen.queryByRole('link', { name: 'Inspect' }) !== null).toBe(offered);
    expect(screen.queryByRole('link', { name: 'Unit barcodes' })).not.toBeInTheDocument();
  });

  it('is closed to an admin', async () => {
    open(PAGE, ['ADMIN']);
    expect(await screen.findByRole('heading', { name: /access|forbidden|allowed/i })).toBeVisible();
    expect(calls).toHaveLength(0);
  });

  it('offers no entry for a shipment that is not received', async () => {
    shipment = INSPECTED;
    open();
    expect(await screen.findByText('Nothing to inspect')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Confirm inspection' })).toBeDisabled();
  });

  it('shows the error state and reads again', async () => {
    vi.stubGlobal('fetch', () => Promise.reject(new TypeError('offline')));
    open();
    expect(await screen.findByText(/could not reach the server/)).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Back to the shipment' })).toBeInTheDocument();
  });
});

describe('record an inspection (UC-INBOUND-009)', () => {
  it('sends quantities without units or location and shows the barcodes', async () => {
    const router = open();
    await quantities(await mug(), '3', '0');
    await quantities(await camera(), '3', '0');
    expect(screen.queryByRole('combobox', { name: /Quarantine/ })).not.toBeInTheDocument();
    await confirm();

    expect(await screen.findByText('IN-000101 was inspected.')).toBeInTheDocument();
    expect(router.state.location.pathname).toBe(`${BASE}/barcodes`);
    expect(sent()[0]?.path).toBe(`${API}/inspect`);
    expect(sent()[0]?.key).toMatch(/^[0-9a-f-]{36}$/);
    expect(sent()[0]?.body).toEqual({
      version: 2,
      lines: [
        { lineId: 'l-1', acceptedQuantity: 3, rejectedQuantity: 0, rejections: [] },
        { lineId: 'l-2', acceptedQuantity: 3, rejectedQuantity: 0, rejections: [] },
      ],
    });
  });

  it('sends reasons, notes, the location and the units in their order', async () => {
    open();
    await quantities(await mug(), '1', '2');
    await reason(await mug(), 'Expired', '1');
    await reason(await mug(), 'Other', '1');
    await userEvent.type(
      within(await mug()).getByRole('textbox', { name: /Note on other/ }),
      ' wet box ',
    );
    const line = await camera();
    await quantities(line, '2', '1');
    await reason(line, 'Damaged', '1');
    await choose(await quarantine(), 'Q-02');

    await userEvent.click(within(line).getByRole('checkbox', { name: /Enter serial numbers/ }));
    await userEvent.type(within(line).getByLabelText('Serial number of unit 1'), ' S1 ');
    await userEvent.click(within(line).getByRole('checkbox', { name: 'Unit 2 is rejected' }));
    await choose(within(line).getByRole('combobox', { name: 'Reason of unit 2' }), 'Damaged');
    await userEvent.type(within(line).getByLabelText('Serial number of unit 3'), 'S2{Enter}');
    expect(sent()).toHaveLength(0);
    await confirm();

    await waitFor(() => expect(sent()).toHaveLength(1));
    expect(sent()[0]?.body).toEqual({
      version: 2,
      quarantineLocationId: 'q-2',
      lines: [
        {
          lineId: 'l-1',
          acceptedQuantity: 1,
          rejectedQuantity: 2,
          rejections: [
            { reasonCode: 'EXPIRED', quantity: 1 },
            { reasonCode: 'OTHER', quantity: 1, note: 'wet box' },
          ],
        },
        {
          lineId: 'l-2',
          acceptedQuantity: 2,
          rejectedQuantity: 1,
          rejections: [{ reasonCode: 'DAMAGED', quantity: 1 }],
          units: [
            { outcome: 'ACCEPTED', manufacturerSerial: 'S1' },
            { outcome: 'REJECTED', reasonCode: 'DAMAGED' },
            { outcome: 'ACCEPTED', manufacturerSerial: 'S2' },
          ],
        },
      ],
    });
    const search = calls.find((c) => c.path === '/api/v1/locations')?.search;
    expect(search?.get('warehouseId')).toBe(WH);
    expect(search?.get('type')).toBe('QUARANTINE');
    expect(search?.get('active')).toBe('true');
  });

  it('checks the entries before sending them', async () => {
    open();
    await mug();
    await confirm();
    expect(await screen.findAllByText('Enter the accepted quantity')).toHaveLength(2);

    await quantities(await mug(), '1', '1');
    await confirm();
    expect(await screen.findByText('Accepted and rejected must add up to 3')).toBeInTheDocument();

    await quantities(await mug(), '2', '1');
    expect(screen.queryByText(/must add up to 3/)).not.toBeInTheDocument();
    await confirm();
    expect(await screen.findByText(/they add up to 0/)).toBeInTheDocument();
    expect(screen.getByText('Select where the rejected goods go')).toBeInTheDocument();

    await reason(await mug(), 'Other', '1');
    await confirm();
    expect(await screen.findByText('Add a note for the reason Other')).toBeInTheDocument();
    expect(screen.getByRole('alert', { name: /missing or do not fit/ })).toHaveTextContent(
      'line 1 (MUG-1), line 2 (CAM-1)',
    );
    expect(sent()).toHaveLength(0);
  });

  it('checks units against the line, also on a later page', async () => {
    shipment = {
      ...SHIPMENT,
      lines: SHIPMENT.lines.map((line) =>
        line.id === 'l-2' ? { ...line, receivedQuantity: 25 } : line,
      ),
    };
    open();
    await quantities(await mug(), '3', '0');
    const line = await camera();
    await quantities(line, '24', '1');
    await reason(line, 'Defective', '1');
    await choose(await quarantine(), 'Q-01');
    await userEvent.click(within(line).getByRole('checkbox', { name: /Enter serial numbers/ }));
    await confirm();
    expect(await screen.findByText(/1 rejected, 0 marked/)).toBeInTheDocument();

    await userEvent.type(within(line).getByLabelText('Serial number of unit 1'), 'A');
    await userEvent.click(within(line).getByRole('button', { name: 'next page' }));
    await userEvent.type(within(line).getByLabelText('Serial number of unit 21'), 'A');
    await userEvent.click(within(line).getByRole('checkbox', { name: 'Unit 22 is rejected' }));
    await userEvent.click(within(line).getByRole('button', { name: 'previous page' }));
    await confirm();
    await userEvent.click(within(line).getByRole('button', { name: 'Show unit 21' }));
    expect(screen.getByText('This serial number is already used on this line')).toBeInTheDocument();
    expect(sent()).toHaveLength(0);
  });

  it.each([
    ['lines[0].acceptedQuantity', 'INSPECTION_QUANTITY_MISMATCH', 'add up to the received'],
    ['lines[0].rejections', 'VALIDATION_FAILED', 'line 1 \\(MUG-1\\)'],
  ])('shows the server error on %s on its line', async (field, code, expected) => {
    write = () => problem(422, code, [[field, 'Server says no.']]);
    open();
    await quantities(await mug(), '2', '1');
    await reason(await mug(), 'Damaged', '1');
    await quantities(await camera(), '3', '0');
    await choose(await quarantine(), 'Q-01');
    await confirm();
    expect(await within(await mug()).findByText('Server says no.')).toBeInTheDocument();
    expect(screen.getByRole('alert', { name: /was not recorded/ })).toHaveTextContent(
      new RegExp(expected),
    );
  });

  it('puts server errors on the chosen reason and on the unit', async () => {
    write = () =>
      problem(422, 'REJECTION_NOTE_REQUIRED', [
        ['lines[1].rejections[0].note', 'Note wanted.'],
        ['lines[1].units[0].manufacturerSerial', 'Serial refused.'],
      ]);
    open();
    const line = await oneDamagedCamera();
    await choose(await quarantine(), 'Q-01');
    await userEvent.click(within(line).getByRole('checkbox', { name: /Enter serial numbers/ }));
    await userEvent.click(within(line).getByRole('checkbox', { name: 'Unit 1 is rejected' }));
    await confirm();
    const note = within(line).getByRole('textbox', { name: /Note on damaged/ });
    await waitFor(() => expect(note).toHaveAccessibleDescription(/Note wanted\./));
    expect(note).toHaveAccessibleDescription(/The seller sees this note/);
    expect(within(line).getByText('Serial refused.')).toBeInTheDocument();
  });

  it('asks for another location if the chosen one cannot be used', async () => {
    write = () => {
      locations = [location('q-2', 'Q-02')];
      return problem(422, 'INVALID_LOCATION', [['quarantineLocationId', 'Not usable.']]);
    };
    open();
    await oneDamagedCamera();
    await choose(await quarantine(), 'Q-01');
    await confirm();
    expect(await screen.findByText('Not usable.')).toBeInTheDocument();
    expect(await quarantine()).toHaveValue('');
    await userEvent.click(await quarantine());
    expect(await screen.findByRole('option', { name: 'Q-02' })).toBeInTheDocument();
    expect(screen.queryByRole('option', { name: 'Q-01' })).not.toBeInTheDocument();
  });

  it('tells a worker and a manager what to do without a quarantine location', async () => {
    locations = [];
    open(PAGE, ['WAREHOUSE_MANAGER']);
    await quantities(await mug(), '2', '1');
    expect(await screen.findByText(/no active quarantine location/)).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Create a location' })).toHaveAttribute(
      'href',
      `/warehouse/locations/new?warehouseId=${WH}`,
    );
  });

  it('loads the locations again after a failure', async () => {
    locationReply = problem(503, 'SERVICE_UNAVAILABLE');
    open();
    await quantities(await mug(), '2', '1');
    expect(await screen.findByText(/locations could not be loaded/)).toBeInTheDocument();
    locationReply = undefined;
    await userEvent.click(screen.getByRole('button', { name: 'Load locations again' }));
    expect(await quarantine()).toBeInTheDocument();
  });

  it('repeats a lost request with the same key', async () => {
    write = () => {
      throw new TypeError('lost');
    };
    open();
    await quantities(await mug(), '3', '0');
    await quantities(await camera(), '3', '0');
    await confirm();
    expect(await screen.findByText(/could not confirm/)).toBeInTheDocument();
    await confirm();
    await waitFor(() => expect(sent()).toHaveLength(2));
    expect(sent()[1]?.key).toBe(sent()[0]?.key);
  });

  it('says that a shipment with nothing accepted is completed', async () => {
    const done: StaffShipment = { ...SHIPMENT, status: 'COMPLETED', version: 3 };
    write = () => {
      shipment = done;
      return { body: done };
    };
    const router = open();
    await quantities(await mug(), '0', '3');
    await reason(await mug(), 'Wrong item', '3');
    await quantities(await camera(), '0', '3');
    await reason(await camera(), 'Missing parts', '3');
    await choose(await quarantine(), 'Q-01');
    await confirm();
    expect(await screen.findByText(/Nothing was accepted, so it is completed/)).toBeInTheDocument();
    expect(router.state.location.pathname).toBe(BASE);
  });

  it('loads a changed shipment again only on request', async () => {
    write = () => {
      shipment = { ...SHIPMENT, version: 9 };
      return problem(409, 'CONCURRENT_MODIFICATION');
    };
    open();
    await quantities(await mug(), '3', '0');
    await quantities(await camera(), '3', '0');
    await confirm();
    await userEvent.click(await screen.findByRole('button', { name: 'Load the current shipment' }));
    expect(within(await mug()).getByRole('textbox', { name: /^Accepted/ })).toHaveValue('');
  });

  it('asks for nothing on a line that did not arrive', async () => {
    shipment = {
      ...SHIPMENT,
      lines: SHIPMENT.lines.map((line) =>
        line.id === 'l-2' ? { ...line, receivedQuantity: 0 } : line,
      ),
    };
    open();
    expect(within(await camera()).getByText(/Nothing was received/)).toBeInTheDocument();
    await quantities(await mug(), '3', '0');
    await confirm();
    await waitFor(() => expect(sent()).toHaveLength(1));
    expect(sent()[0]?.body).toMatchObject({
      lines: [{}, { lineId: 'l-2', acceptedQuantity: 0, rejectedQuantity: 0, rejections: [] }],
    });
  });

  it('asks before the entries are lost', async () => {
    const router = open();
    await quantities(await mug(), '3', '0');
    await userEvent.click(screen.getByRole('link', { name: 'Cancel' }));
    await userEvent.click(await screen.findByRole('button', { name: 'Keep editing' }));
    expect(router.state.location.pathname).toBe(PAGE);
  });
});

describe('unit barcodes (UC-INBOUND-009, BR-8)', () => {
  it('lists the barcodes in the order of the units and prints them', async () => {
    shipment = INSPECTED;
    const print = vi.fn();
    vi.stubGlobal('print', print);
    open(BASE, ['ADMIN']);
    await userEvent.click(await screen.findByRole('link', { name: 'Unit barcodes' }));
    const table = await screen.findByRole('table', { name: 'Line 2: CAM-1 - Camera' });
    const rows = within(table).getAllByRole('row').slice(1);
    expect(rows.map((row) => row.textContent)).toEqual([
      '1IU0000000001AcceptedS1-',
      '2IU0000000002Rejected-Damaged',
      '3IU0000000003AcceptedS2-',
    ]);
    await userEvent.click(screen.getByRole('button', { name: 'Print' }));
    expect(print).toHaveBeenCalled();
  });

  it('has an empty state', async () => {
    open(`${BASE}/barcodes`);
    expect(await screen.findByText('No unit barcodes')).toBeInTheDocument();
  });

  it('shows the error state', async () => {
    shipment = INSPECTED;
    vi.stubGlobal('fetch', () => Promise.reject(new TypeError('offline')));
    open(`${BASE}/barcodes`);
    expect(await screen.findByText(/could not reach the server/)).toBeInTheDocument();
  });
});
