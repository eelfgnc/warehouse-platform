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
import * as putAwayValues from './putAwayValues';
import type { StaffShipment, StaffShipmentUnit } from './types';

vi.mock('react-oidc-context', () => ({ useAuth: vi.fn(), hasAuthParams: () => false }));
// the real functions, with a spy: 5,001 rows cannot be typed in a test
vi.mock('./putAwayValues', { spy: true });
// Mantine scrolls to the chosen option of a select, which jsdom does not implement.
Element.prototype.scrollIntoView ??= () => {};

const API = `/api/v1/ops/inbound-shipments/${ID}`;
const BASE = `/warehouse/inbound-shipments/${ID}`;
const PAGE = `${BASE}/put-away`;

const unit = (index: number, extra: Partial<StaffShipmentUnit> = {}): StaffShipmentUnit => ({
  index,
  unitId: `u-${index}`,
  barcode: `IU-${index}`,
  outcome: 'ACCEPTED',
  placed: false,
  ...extra,
});

/** 10 mugs and 2 cameras are accepted, one camera is rejected. */
function inspected(mugsPlaced = 0, camerasPlaced: number[] = []): StaffShipment {
  const placed = [mugsPlaced, camerasPlaced.length];
  const lines = RECEIVED.lines.map((line, index) => {
    const acceptedQuantity = index === 0 ? 10 : 2;
    const putAwayQuantity = placed[index] ?? 0;
    return {
      ...line,
      receivedQuantity: index === 0 ? 10 : 3,
      acceptedQuantity,
      rejectedQuantity: index === 0 ? 0 : 1,
      putAwayQuantity,
      remainingPutAwayQuantity: acceptedQuantity - putAwayQuantity,
      units:
        index === 0
          ? []
          : [
              unit(0, { placed: camerasPlaced.includes(0) }),
              unit(1, { placed: camerasPlaced.includes(1) }),
              unit(2, { outcome: 'REJECTED' }),
            ],
    };
  });
  const done = lines.every((line) => line.remainingPutAwayQuantity === 0);
  return { ...RECEIVED, status: done ? 'COMPLETED' : 'INSPECTED', version: 3, lines };
}

const location = (id: string, code: string) => ({
  id,
  warehouseId: WH,
  code,
  type: 'STORAGE',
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
let locations: ReturnType<typeof location>[];
/** Answers the put away; may throw to lose the answer. */
let write: () => Reply;

beforeEach(() => {
  calls.length = 0;
  shipment = inspected();
  locations = [location('s-1', 'A-01'), location('s-2', 'A-02')];
  write = () => {
    shipment = inspected(4);
    return { body: shipment };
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
    const q = call.search.get('q') ?? '';
    const content = locations.filter((l) => l.code.startsWith(q)).slice(0, 100);
    const page = { number: 0, size: 100, totalElements: content.length, totalPages: 1 };
    return { body: { content, page } };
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

const mugs = () => screen.findByRole('group', { name: 'Line 1: MUG-1 - Coffee Mug' });
const cameras = () => screen.findByRole('group', { name: 'Line 2: CAM-1 - Camera' });
const record = () => userEvent.click(screen.getByRole('button', { name: 'Record put away' }));

async function place(name: string, code: string) {
  await userEvent.click(await screen.findByRole('combobox', { name: `Storage ${name}` }));
  await userEvent.click(await screen.findByRole('option', { name: code }));
}

const quantity = (name: string) => screen.getByRole('textbox', { name: `Quantity for ${name}` });
const scan = (name: string, text: string) =>
  userEvent.type(screen.getByRole('textbox', { name: `Unit barcode for ${name}` }), text);

const MUG1 = 'location 1 of line 1';
const MUG2 = 'location 2 of line 1';
const CAM1 = 'location 1 of line 2';

/** 4 mugs to A-01. */
async function fourMugs() {
  await mugs();
  await place(MUG1, 'A-01');
  await userEvent.type(quantity(MUG1), '4');
}

describe('put away (UC-INBOUND-010)', () => {
  it.each([
    ['WAREHOUSE_WORKER', true],
    ['WAREHOUSE_MANAGER', true],
    ['ADMIN', false],
  ])('offers %s the put away of an inspected shipment: %s', async (role, offered) => {
    open(BASE, [role]);
    await screen.findByRole('heading', { name: 'IN-000101' });
    expect(screen.queryByRole('link', { name: 'Put away' }) !== null).toBe(offered);
  });

  it('is closed to an admin', async () => {
    open(PAGE, ['ADMIN']);
    expect(await screen.findByRole('heading', { name: /access|forbidden|allowed/i })).toBeVisible();
    expect(calls).toHaveLength(0);
  });

  it('asks only for active storage locations of the warehouse, one page', async () => {
    open();
    await mugs();
    await waitFor(() => expect(calls.some((c) => c.path === '/api/v1/locations')).toBe(true));
    const search = calls.find((c) => c.path === '/api/v1/locations')?.search;
    expect(search?.get('warehouseId')).toBe(WH);
    expect(search?.getAll('type')).toEqual(['STORAGE']);
    expect(search?.get('active')).toBe('true');
    expect(search?.get('size')).toBe('100');
  });

  it('records a part, shows what remains and starts over', async () => {
    open();
    expect(await mugs()).toHaveTextContent('Remaining: 10 (accepted 10, put away 0)');
    await fourMugs();
    await record();

    expect(await screen.findByText(/put away for IN-000101 was recorded/)).toBeVisible();
    expect(sent()[0]?.path).toBe(`${API}/put-aways`);
    // neither a version nor the untouched camera line is sent
    expect(sent()[0]?.body).toEqual({
      items: [{ lineId: 'l-1', locationId: 's-1', quantity: 4 }],
    });
    expect(await mugs()).toHaveTextContent('Remaining: 6 (accepted 10, put away 4)');
    expect(quantity(MUG1)).toHaveValue('');
    expect(screen.getByRole('combobox', { name: `Storage ${MUG1}` })).toHaveValue('');
  });

  it('refuses more than 5,000 entries before sending (TL-12a)', async () => {
    const item = { lineId: 'l-1', locationId: 's-1', quantity: 1 };
    const request = (count: number) => ({
      input: { items: Array.from({ length: count }, () => item) },
      origins: [],
    });
    expect(putAwayValues.putAwaySizeProblem(request(5000))).toBeUndefined();
    vi.mocked(putAwayValues.toPutAway).mockReturnValueOnce(request(5001));
    open();
    await fourMugs();
    await record();
    expect(screen.getByRole('alert')).toHaveTextContent(
      'at most 5,000 entries (one per line and location); this one has 5,001. Record it in several steps.',
    );
    expect(sent()).toHaveLength(0);
  });

  it('sends the same content as a new put away with a new key', async () => {
    open();
    await fourMugs();
    await record();
    await screen.findByText(/was recorded/);
    await fourMugs();
    await record();

    await waitFor(() => expect(sent()).toHaveLength(2));
    expect(sent()[1]?.body).toEqual(sent()[0]?.body);
    expect(sent()[1]?.key).not.toBe(sent()[0]?.key);
  });

  it('splits a line over locations and places units by scanned barcode', async () => {
    shipment = inspected(0);
    write = () => {
      shipment = inspected(10, [0, 1]);
      return { body: shipment };
    };
    const router = open();
    await mugs();
    await place(MUG1, 'A-01');
    await userEvent.type(quantity(MUG1), '7');
    await userEvent.click(screen.getByRole('button', { name: 'Add a location to line 1' }));
    await place(MUG2, 'A-02');
    await userEvent.type(quantity(MUG2), '3');
    await place(CAM1, 'A-02');
    // the scanner ends each code with Enter, which must not submit
    await scan(CAM1, ' IU-1 {Enter}');
    await scan(CAM1, 'IU-0');
    await userEvent.click(screen.getByRole('button', { name: `Add unit to ${CAM1}` }));
    expect(await cameras()).toHaveTextContent('2 units entered');
    expect(sent()).toHaveLength(0);
    await record();

    expect(await screen.findByText(/so it is completed/)).toBeVisible();
    expect(sent()[0]?.body).toEqual({
      items: [
        { lineId: 'l-1', locationId: 's-1', quantity: 7 },
        { lineId: 'l-1', locationId: 's-2', quantity: 3 },
        { lineId: 'l-2', locationId: 's-2', unitBarcodes: ['IU-1', 'IU-0'] },
      ],
    });
    await waitFor(() => expect(router.state.location.pathname).toBe(BASE));
  });

  it('refuses barcodes that cannot be placed, and lets a scanned one be removed', async () => {
    shipment = inspected(0, [0]);
    open();
    await cameras();
    for (const [code, message] of [
      ['IU-0', /IU-0 is not a unit of this line/], // placed already
      ['IU-2', /IU-2 is not a unit of this line/], // rejected
      ['iu-1', /iu-1 is not a unit of this line/], // other letter case
    ] as const) {
      await scan(CAM1, `${code}{Enter}`);
      expect(screen.getByText(message)).toBeVisible();
      expect(screen.getByRole('textbox', { name: `Unit barcode for ${CAM1}` })).toHaveValue('');
    }
    await scan(CAM1, 'IU-1{Enter}');
    await scan(CAM1, 'IU-1{Enter}');
    expect(screen.getByText('IU-1 is already entered')).toBeVisible();
    await userEvent.click(screen.getByRole('button', { name: 'Remove IU-1' }));
    expect(await cameras()).toHaveTextContent('0 units entered');
  });

  it('checks the entries before sending', async () => {
    open();
    await mugs();
    await record();
    expect(screen.getByText('Enter at least one location with what you put there.')).toBeVisible();

    await userEvent.type(quantity(MUG1), '11');
    await scan(CAM1, 'IU-1');
    await record();
    expect(screen.getAllByText('Select a location')).toHaveLength(2);
    expect(screen.getByText('Only 10 left to put away on this line')).toBeVisible();
    expect(screen.getByText('Add this barcode or clear the field')).toBeVisible();
    expect(screen.getByText(/Check line 1 \(MUG-1\), line 2 \(CAM-1\)/)).toBeVisible();

    await userEvent.clear(quantity(MUG1));
    await userEvent.type(quantity(MUG1), '6');
    await place(MUG1, 'A-01');
    await userEvent.click(screen.getByRole('button', { name: 'Add a location to line 1' }));
    await place(MUG2, 'A-01');
    await userEvent.type(quantity(MUG2), '6');
    await record();
    expect(screen.getByText('This location is already used for this line')).toBeVisible();
    expect(screen.getByText('Only 10 left to put away on this line')).toBeVisible();
    expect(sent()).toHaveLength(0);

    await userEvent.click(screen.getByRole('button', { name: `Remove ${MUG2}` }));
    await userEvent.click(screen.getByRole('button', { name: `Remove ${CAM1}` }));
    await record();
    await waitFor(() => expect(sent()).toHaveLength(1));
  });

  it('shows the server refusal on the row and the new remaining quantity', async () => {
    write = () => {
      shipment = inspected(8);
      return problem(422, 'PUT_AWAY_EXCEEDS_ACCEPTED', [
        ['items[0].quantity', 'More would be put away than was accepted.'],
      ]);
    };
    open();
    await fourMugs();
    await record();

    expect(await screen.findByText('The put away was not recorded')).toBeVisible();
    expect(screen.getByText('More would be put away than was accepted.')).toBeVisible();
    await waitFor(async () => expect(await mugs()).toHaveTextContent('Remaining: 2'));
    // what was entered stays, to be corrected
    expect(quantity(MUG1)).toHaveValue('4');
  });

  it('shows a barcode refusal at the units of the line', async () => {
    write = () =>
      problem(422, 'UNKNOWN_UNIT_BARCODE', [['items[0].unitBarcodes[0]', 'Not an open unit.']]);
    open();
    await cameras();
    await place(CAM1, 'A-01');
    await scan(CAM1, 'IU-0{Enter}');
    await record();
    expect(await screen.findByText('IU-0: Not an open unit.')).toBeVisible();
  });

  it('asks again for a location that the server refuses', async () => {
    write = () => {
      locations = [location('s-2', 'A-02')];
      return problem(422, 'INVALID_LOCATION', [['items[0].locationId', 'Not a storage location.']]);
    };
    open();
    await fourMugs();
    await record();

    expect(await screen.findByText('Not a storage location.')).toBeVisible();
    expect(screen.getByRole('combobox', { name: `Storage ${MUG1}` })).toHaveValue('');
    await place(MUG1, 'A-02');
    expect(screen.queryByRole('option', { name: 'A-01' })).not.toBeInTheDocument();
  });

  it('repeats an unconfirmed put away unchanged, with the same key', async () => {
    write = () => {
      // recorded, but the answer is lost: nothing is left to place with these barcodes
      shipment = inspected(0, [0]);
      throw new TypeError('lost');
    };
    open();
    await cameras();
    await place(CAM1, 'A-01');
    await scan(CAM1, 'IU-0{Enter}');
    await record();

    expect(
      await screen.findByText('We could not confirm that the put away was recorded'),
    ).toBeVisible();
    await waitFor(async () => expect(await cameras()).toHaveTextContent('Remaining: 1'));
    expect(screen.getByRole('button', { name: 'Remove IU-0' })).toBeDisabled();
    expect(screen.queryByRole('button', { name: 'Record put away' })).not.toBeInTheDocument();

    write = () => ({ body: shipment });
    await userEvent.click(screen.getByRole('button', { name: 'Send again' }));
    expect(await screen.findByText(/was recorded\./)).toBeVisible();
    expect(sent()[1]?.key).toBe(sent()[0]?.key);
    expect(sent()[1]?.body).toEqual(sent()[0]?.body);
    expect(await cameras()).toHaveTextContent('0 units entered');
  });

  it('lets the entries of an unconfirmed put away be discarded', async () => {
    write = () => problem(503, 'SERVICE_UNAVAILABLE');
    open();
    await fourMugs();
    await record();
    await userEvent.click(await screen.findByRole('button', { name: 'Discard my entries' }));
    expect(quantity(MUG1)).toHaveValue('');
    expect(screen.getByRole('button', { name: 'Record put away' })).toBeEnabled();
  });

  it('asks before entries are lost', async () => {
    const router = open();
    await mugs();
    await userEvent.type(quantity(MUG1), '4');
    await userEvent.click(screen.getByRole('link', { name: 'Back to the shipment' }));
    const dialog = await screen.findByRole('dialog', { name: 'Discard your changes?' });
    expect(dialog).toHaveTextContent('Your changes on this put away are not saved.');
    await userEvent.click(within(dialog).getByRole('button', { name: 'Discard changes' }));
    await waitFor(() => expect(router.state.location.pathname).toBe(BASE));
  });

  it('has nothing to do for a completed shipment', async () => {
    shipment = inspected(10, [0, 1]);
    open();
    expect(await screen.findByText('Nothing to put away')).toBeVisible();
    expect(screen.getByRole('button', { name: 'Record put away' })).toBeDisabled();
    expect(await mugs()).toHaveTextContent('All accepted units are put away.');
  });

  it('says when the warehouse has no storage location', async () => {
    locations = [];
    open(PAGE, ['WAREHOUSE_MANAGER']);
    expect(await screen.findByText('No storage location')).toBeVisible();
    expect(screen.getByRole('link', { name: 'Create a location' })).toHaveAttribute(
      'href',
      `/warehouse/locations/new?warehouseId=${WH}`,
    );
  });

  it('searches a location by its code when there are too many to list', async () => {
    locations = [
      ...Array.from({ length: 100 }, (_, i) => location(`a-${i}`, `A-${1000 + i}`)),
      location('z', 'Z-99'),
    ];
    open();
    await mugs();
    const select = screen.getByRole('combobox', { name: `Storage ${MUG1}` });
    await userEvent.type(select, 'z-99');
    await userEvent.click(await screen.findByRole('option', { name: 'Z-99' }));
    expect(select).toHaveValue('Z-99');
    expect(calls.some((c) => c.search.get('q') === 'Z-99')).toBe(true);
  });
});
