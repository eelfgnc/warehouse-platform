import { Notifications } from '@mantine/notifications';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { useAuth } from 'react-oidc-context';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { AppRoutes } from '../routes';
import { fakeAuth } from '../test/auth';
import { renderWithProviders } from '../test/render';
import type { Warehouse } from '../warehouses/api';
import type { Location } from './types';

vi.mock('react-oidc-context', () => ({ useAuth: vi.fn(), hasAuthParams: () => false }));
// Mantine scrolls to the chosen option of a select, which jsdom does not implement.
Element.prototype.scrollIntoView ??= () => {};

const API = '/api/v1/locations';
const PAGE = '/warehouse/locations';
const WH1: Warehouse = {
  id: '0198c0de-0000-7000-8000-000000000001',
  code: 'WH1',
  name: 'Main',
  address: { line1: 'Street 1', city: 'Izmir', postalCode: '35000', country: 'TR' },
  timeZone: 'Europe/Istanbul',
  dayStartTime: '07:30',
  defaultForInbound: true,
  active: true,
  createdAt: '2026-12-01T10:00:00.000Z',
  updatedAt: '2026-12-01T10:00:00.000Z',
  version: 1,
};
const WH2: Warehouse = {
  ...WH1,
  id: '0198c0de-0000-7000-8000-000000000002',
  code: 'WH2',
  name: 'Second',
  defaultForInbound: false,
};
const BIN: Location = {
  id: '0198c0de-0000-7000-8000-00000000000a',
  warehouseId: WH1.id,
  code: 'A-01',
  type: 'STORAGE',
  active: true,
  createdAt: '2026-12-02T10:00:00.000Z',
  updatedAt: '2026-12-02T10:00:00.000Z',
  version: 3,
};
const OLD: Location = {
  ...BIN,
  id: '0198c0de-0000-7000-8000-00000000000b',
  code: 'B-01',
  type: 'QUARANTINE',
  active: false,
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
const paged = (content: unknown[], total = content.length): Reply => ({
  body: { content, page: { number: 0, size: 100, totalElements: total, totalPages: 1 } },
});

const calls: Call[] = [];
let warehouses: Warehouse[];
let locations: Location[];
/** Overrides the answer of writing calls; may throw to lose the answer. */
let write: ((call: Call) => Reply) | undefined;
let listReply: Reply | undefined;
/** Writing calls wait for this. */
let gate: Promise<void> | undefined;

beforeEach(() => {
  calls.length = 0;
  warehouses = [WH1, WH2];
  locations = [BIN, OLD];
  write = undefined;
  listReply = undefined;
  gate = undefined;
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
    if (call.method !== 'GET') await gate;
    const reply = answer(call);
    return new Response(JSON.stringify(reply.body), {
      status: reply.status ?? 200,
      headers: { 'Content-Type': 'application/json' },
    });
  });
});

function answer(call: Call): Reply {
  if (call.method !== 'GET') return write ? write(call) : { body: BIN };
  if (call.path === '/api/v1/warehouses') return paged(warehouses);
  if (call.path === API) return listReply ?? paged(locations);
  const found =
    locations.find((l) => call.path === `${API}/${l.id}`) ??
    warehouses.find((w) => call.path === `/api/v1/warehouses/${w.id}`);
  return found ? { body: found } : problem(404, 'RESOURCE_NOT_FOUND');
}

const sent = () => calls.filter((c) => c.method !== 'GET');
const lastList = () => calls.filter((c) => c.path === API && c.method === 'GET').at(-1)?.search;
const click = async (name: string) => userEvent.click(await screen.findByRole('button', { name }));
const field = (name: RegExp) => screen.getByRole('textbox', { name });
// jsdom never finishes the dropdown transition, so its options count as hidden: find them by text.
const select = async (name: RegExp, option: string) => {
  await userEvent.click(await screen.findByRole('combobox', { name }));
  await userEvent.click(await screen.findByText(option, { selector: '[role="option"] *' }));
};

function open(path: string, role = 'WAREHOUSE_MANAGER') {
  vi.mocked(useAuth).mockReturnValue(fakeAuth({ roles: [role] }));
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  renderWithProviders(
    <QueryClientProvider client={client}>
      <AppRoutes />
      <Notifications />
    </QueryClientProvider>,
    [path],
  );
}

describe('location list (UC-WAREHOUSE-007)', () => {
  it('lists by code with the warehouse, type and status', async () => {
    open(PAGE);
    const row = (await screen.findByRole('link', { name: 'B-01' })).closest('tr') as HTMLElement;
    expect(await within(row).findByText('WH1')).toBeInTheDocument();
    expect(within(row).getByText('Quarantine')).toBeInTheDocument();
    expect(within(row).getByText('Inactive')).toBeInTheDocument();
    expect(lastList()?.get('sort')).toBe('code,asc');
  });

  it('sends the filters of the URL to the API', async () => {
    open(`${PAGE}?warehouseId=${WH2.id}&type=QUARANTINE&active=true&q=a-0`);
    await screen.findByRole('link', { name: 'A-01' });
    expect(Object.fromEntries(lastList() ?? [])).toMatchObject({
      warehouseId: WH2.id,
      type: 'QUARANTINE',
      active: 'true',
      q: 'a-0',
    });
  });

  it('changes the filters and leaves out invalid ones', async () => {
    open(`${PAGE}?warehouseId=nonsense&type=ATTIC`);
    await screen.findByRole('link', { name: 'A-01' });
    expect(lastList()?.has('warehouseId')).toBe(false);
    expect(lastList()?.has('type')).toBe(false);
    await select(/Warehouse/, 'WH2 - Second');
    await select(/Type/, 'Packing');
    await select(/Status/, 'Inactive');
    await userEvent.type(field(/Code starts with/), 'c{Enter}');
    await waitFor(() =>
      expect(Object.fromEntries(lastList() ?? [])).toMatchObject({
        warehouseId: WH2.id,
        type: 'PACKING',
        active: 'false',
        q: 'c',
      }),
    );
    await select(/Type/, 'All types');
    await waitFor(() => expect(lastList()?.has('type')).toBe(false));
  });

  it('shows the empty states', async () => {
    locations = [];
    open(`${PAGE}?active=true`);
    expect(await screen.findByText('No locations match the filters')).toBeInTheDocument();
    await click('Clear filters');
    expect(await screen.findByText('No locations yet')).toBeInTheDocument();
  });

  it('shows a failed load with a retry', async () => {
    listReply = problem(503, 'SERVICE_UNAVAILABLE');
    open(PAGE);
    expect(await screen.findByText(/temporarily unavailable/)).toBeInTheDocument();
    listReply = undefined;
    await click('Try again');
    expect(await screen.findByRole('link', { name: 'A-01' })).toBeInTheDocument();
  });

  it('is read-only for workers', async () => {
    open(PAGE, 'WAREHOUSE_WORKER');
    await screen.findByRole('link', { name: 'A-01' });
    expect(screen.queryByRole('link', { name: 'Create location' })).not.toBeInTheDocument();
    await userEvent.click(screen.getByRole('link', { name: 'A-01' }));
    expect(await screen.findByRole('heading', { name: 'Location A-01' })).toBeInTheDocument();
    expect(screen.queryByRole('link', { name: 'Edit' })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Deactivate' })).not.toBeInTheDocument();
  });

  it.each([`${PAGE}/new`, `${PAGE}/${BIN.id}/edit`])('refuses workers at %s', async (path) => {
    open(path, 'WAREHOUSE_WORKER');
    expect(await screen.findByRole('heading', { name: 'Access denied' })).toBeInTheDocument();
  });

  it('shows an unknown or out-of-scope location as not found', async () => {
    open(`${PAGE}/unknown`);
    expect(await screen.findByText(/could not find/)).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Back to locations' })).toBeInTheDocument();
  });
});

describe('create location (UC-WAREHOUSE-006)', () => {
  const fill = async (code = 'a-02') => {
    await select(/Warehouse/, 'WH1 - Main');
    await userEvent.type(field(/Code/), code);
    await select(/Type/, 'Storage');
  };

  it('offers only active warehouses and sends the code in upper case', async () => {
    warehouses = [WH1, WH2, { ...WH2, id: 'w3', code: 'WH3', name: 'Closed', active: false }];
    write = () => ({ status: 201, body: BIN });
    open(`${PAGE}/new`);
    await userEvent.click(await screen.findByRole('combobox', { name: /Warehouse/ }));
    expect(
      screen.queryByText('WH3 - Closed', { selector: '[role="option"] *' }),
    ).not.toBeInTheDocument();
    await userEvent.keyboard('{Escape}');
    await fill();
    await click('Create location');
    expect(await screen.findByRole('heading', { name: 'Location A-01' })).toBeInTheDocument();
    expect(sent()).toMatchObject([
      { method: 'POST', path: API, body: { warehouseId: WH1.id, code: 'A-02', type: 'STORAGE' } },
    ]);
    expect(sent()[0]?.key).toBeTruthy();
  });

  it('preselects the only warehouse and checks the input', async () => {
    warehouses = [WH1];
    open(`${PAGE}/new`);
    await userEvent.type(await screen.findByRole('textbox', { name: /Code/ }), '-x');
    await click('Create location');
    expect(screen.getByText(/starting with a letter or digit/)).toBeInTheDocument();
    expect(screen.getByText('Select a type')).toBeInTheDocument();
    expect(screen.queryByText('Select a warehouse')).not.toBeInTheDocument();
    expect(sent()).toHaveLength(0);
  });

  it('cannot be used without an active warehouse', async () => {
    warehouses = [];
    open(`${PAGE}/new`);
    expect(await screen.findByText('No active warehouse')).toBeInTheDocument();
  });

  it.each([
    [problem(409, 'DUPLICATE_LOCATION_CODE'), /code already exists/],
    [problem(422, 'WAREHOUSE_INACTIVE'), /warehouse is deactivated/],
    [problem(404, 'RESOURCE_NOT_FOUND'), /could not find/],
    [
      problem(422, 'VALIDATION_FAILED', [{ field: 'code', message: 'must be nicer' }]),
      /must be nicer/,
    ],
  ])('shows a refusal %#', async (reply, text) => {
    write = () => reply;
    open(`${PAGE}/new`);
    await fill();
    await click('Create location');
    expect(await screen.findByText(text)).toBeInTheDocument();
    expect(screen.queryByText(/could not confirm/)).not.toBeInTheDocument();
  });

  it('disables the fields while saving and repeats a lost request with the same key', async () => {
    let release = () => {};
    gate = new Promise((resolve) => (release = resolve));
    write = () => {
      throw new TypeError('offline');
    };
    open(`${PAGE}/new`);
    await fill();
    await click('Create location');
    expect(field(/Code/)).toBeDisabled();
    expect(screen.getByRole('combobox', { name: /Warehouse/ })).toBeDisabled();
    expect(screen.getByRole('combobox', { name: /Type/ })).toBeDisabled();
    release();
    expect(
      await screen.findByText('We could not confirm that the location was saved'),
    ).toBeInTheDocument();
    write = () => ({ status: 201, body: BIN });
    await click('Create location');
    await screen.findByRole('heading', { name: 'Location A-01' });
    expect(sent()[1]?.key).toBe(sent()[0]?.key);
  });

  it('does not redirect after the form was left', async () => {
    let release = () => {};
    gate = new Promise((resolve) => (release = resolve));
    write = () => ({ status: 201, body: { ...BIN, code: 'A-02' } });
    open(`${PAGE}/new`);
    await fill();
    await click('Create location');
    await userEvent.click(screen.getByRole('link', { name: 'Cancel' }));
    await screen.findByRole('link', { name: 'A-01' });
    release();
    expect(await screen.findByText('A-02 was created.')).toBeInTheDocument();
    expect(screen.getByRole('heading', { name: 'Locations' })).toBeInTheDocument();
  });

  it('reports a failure after the form was left', async () => {
    let release = () => {};
    gate = new Promise((resolve) => (release = resolve));
    write = () => problem(422, 'WAREHOUSE_INACTIVE');
    open(`${PAGE}/new`);
    await fill();
    await click('Create location');
    await userEvent.click(screen.getByRole('link', { name: 'Cancel' }));
    await screen.findByRole('link', { name: 'A-01' });
    release();
    expect(await screen.findByText(/A-02: The location was not saved/)).toBeInTheDocument();
  });
});

describe('edit location (UC-WAREHOUSE-008)', () => {
  const EDIT = `${PAGE}/${BIN.id}/edit`;
  const rename = async (code: string) => {
    const input = await screen.findByRole('textbox', { name: /Code/ });
    await userEvent.clear(input);
    await userEvent.type(input, code);
  };

  it('sends code, type and the version shown; the warehouse is fixed', async () => {
    write = () => {
      locations = [{ ...BIN, code: 'A-09', version: 4 }];
      return { body: locations[0] };
    };
    open(EDIT);
    await rename('a-09');
    expect(screen.getByRole('combobox', { name: /Warehouse/ })).toBeDisabled();
    await click('Save changes');
    expect(await screen.findByRole('heading', { name: 'Location A-09' })).toBeInTheDocument();
    expect(sent()).toMatchObject([
      { method: 'PUT', body: { code: 'A-09', type: 'STORAGE', version: 3 } },
    ]);
  });

  it('suggests a stock move when a location with stock changes its type', async () => {
    write = () => problem(409, 'LOCATION_NOT_EMPTY');
    open(EDIT);
    await select(/Type/, 'Packing');
    await click('Save changes');
    expect(await screen.findByText(/Move the stock to another location/)).toBeInTheDocument();
    expect(screen.getByText(/A stock move takes unreserved stock/)).toBeInTheDocument();
  });

  it('stays neutral when the stock cannot be checked', async () => {
    write = () => problem(503, 'SERVICE_UNAVAILABLE');
    open(EDIT);
    await select(/Type/, 'Packing');
    await click('Save changes');
    expect(await screen.findByText(/could not confirm/)).toBeInTheDocument();
    expect(screen.getByText(/nothing was changed/)).toBeInTheDocument();
  });

  it('reloads after a conflict', async () => {
    write = () => problem(409, 'CONCURRENT_MODIFICATION');
    open(EDIT);
    await rename('a-09');
    await click('Save changes');
    expect(await screen.findByText(/changed in the meantime/)).toBeInTheDocument();
    locations = [{ ...BIN, code: 'Z-01', version: 7 }];
    await click('Discard my changes and reload');
    await waitFor(() => expect(field(/Code/)).toHaveValue('Z-01'));
    write = () => ({ body: locations[0] });
    await click('Save changes');
    await waitFor(() => expect(sent()[1]?.body).toMatchObject({ version: 7 }));
  });
});

describe('deactivate and reactivate (UC-WAREHOUSE-009)', () => {
  it.each([
    ['Deactivate', BIN, 'deactivate', false, 'Inactive'],
    ['Reactivate', OLD, 'reactivate', true, 'Active'],
  ])('%s sends the version shown', async (button, location, path, active, badge) => {
    write = () => {
      const changed = { ...location, active, version: 4 };
      locations = [changed];
      return { body: changed };
    };
    open(`${PAGE}/${location.id}`, 'ADMIN');
    await click(button);
    await click('Confirm');
    expect(await screen.findByText(badge)).toBeInTheDocument();
    expect(sent()).toMatchObject([{ path: `${API}/${location.id}/${path}`, body: { version: 3 } }]);
    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
  });

  it('suggests a stock move for a location with stock', async () => {
    write = () => problem(409, 'LOCATION_NOT_EMPTY');
    open(`${PAGE}/${BIN.id}`);
    await click('Deactivate');
    await click('Confirm');
    expect(await screen.findByText('The location was not deactivated')).toBeInTheDocument();
    expect(screen.getByText(/Move the stock to another location/)).toBeInTheDocument();
    expect(screen.getByText(/A stock move takes unreserved stock/)).toBeInTheDocument();
  });

  it('stays open while running and stays neutral about an unknown outcome', async () => {
    let release = () => {};
    gate = new Promise((resolve) => (release = resolve));
    write = () => problem(503, 'SERVICE_UNAVAILABLE');
    open(`${PAGE}/${BIN.id}`);
    await click('Deactivate');
    await click('Confirm');
    expect(screen.getByRole('button', { name: 'Cancel' })).toBeDisabled();
    await userEvent.keyboard('{Escape}');
    release();
    expect(
      await screen.findByText('We could not confirm that the location was deactivated'),
    ).toBeInTheDocument();
    expect(screen.getByText(/nothing was changed/)).toBeInTheDocument();
    await userEvent.keyboard('{Escape}');
    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
  });

  it('notices that a lost request was carried out', async () => {
    write = () => {
      locations = [{ ...BIN, active: false, version: 4 }];
      throw new TypeError('offline');
    };
    open(`${PAGE}/${BIN.id}`);
    await click('Deactivate');
    await click('Confirm');
    expect(await screen.findByText(/already inactive/)).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Confirm' })).toBeDisabled();
  });

  it('shows a refused state change', async () => {
    write = () => problem(409, 'INVALID_STATE_TRANSITION');
    open(`${PAGE}/${BIN.id}`);
    await click('Deactivate');
    await click('Confirm');
    expect(await screen.findByText(/not possible in the current state/)).toBeInTheDocument();
  });

  it('does not reactivate in a deactivated warehouse', async () => {
    warehouses = [{ ...WH1, active: false }];
    open(`${PAGE}/${OLD.id}`);
    await screen.findByText('WH1 - Main');
    await click('Reactivate');
    expect(await screen.findByText(/Reactivate the warehouse first/)).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Confirm' })).toBeDisabled();
    expect(sent()).toHaveLength(0);
  });
});
