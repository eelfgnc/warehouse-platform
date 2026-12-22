import { Notifications } from '@mantine/notifications';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { fireEvent, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { useAuth } from 'react-oidc-context';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { AppRoutes } from '../routes';
import { fakeAuth } from '../test/auth';
import { renderWithProviders } from '../test/render';
import type { Warehouse } from './api';

vi.mock('react-oidc-context', () => ({ useAuth: vi.fn(), hasAuthParams: () => false }));

const API = '/api/v1/warehouses';
const PAGE = '/admin/warehouses';
const MAIN: Warehouse = {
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
  version: 4,
};
const SECOND: Warehouse = {
  ...MAIN,
  id: '0198c0de-0000-7000-8000-000000000002',
  code: 'WH2',
  name: 'Second',
  defaultForInbound: false,
};
const CLOSED: Warehouse = {
  ...SECOND,
  id: '0198c0de-0000-7000-8000-000000000003',
  code: 'WH3',
  name: 'Closed',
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

const calls: Call[] = [];
let stored: Warehouse[];
/** Overrides the answer of writing calls. */
let write: ((call: Call) => Reply) | undefined;
/** Writing calls wait for this. */
let gate: Promise<void> | undefined;

beforeEach(() => {
  calls.length = 0;
  stored = [MAIN, SECOND, CLOSED];
  write = undefined;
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
  if (call.method !== 'GET') return write ? write(call) : { body: MAIN };
  if (call.path === API) {
    // one warehouse per page: the screen has to load all pages
    const number = Number(call.search.get('page'));
    const page = { number, size: 1, totalElements: stored.length, totalPages: stored.length };
    return { body: { content: stored.slice(number, number + 1), page } };
  }
  const found = stored.find((w) => call.path === `${API}/${w.id}`);
  return found ? { body: found } : problem(404, 'RESOURCE_NOT_FOUND');
}

const sent = () => calls.filter((c) => c.method !== 'GET');
const click = async (name: string) => userEvent.click(await screen.findByRole('button', { name }));

function open(path: string, role = 'ADMIN') {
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

describe('warehouse dialog', () => {
  it('stays open until the answer is there', async () => {
    let release = () => {};
    gate = new Promise((resolve) => (release = resolve));
    write = () => problem(503, 'SERVICE_UNAVAILABLE');
    open(`${PAGE}/${SECOND.id}`);
    await click('Deactivate');
    await click('Confirm');
    expect(screen.getByRole('button', { name: 'Cancel' })).toBeDisabled();
    await userEvent.keyboard('{Escape}');
    release();
    expect(await screen.findByText(/temporarily unavailable/)).toBeInTheDocument();
    await userEvent.keyboard('{Escape}');
    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
  });
});

describe('warehouse list (UC-WAREHOUSE-002)', () => {
  it('shows the warehouses of all pages and marks the inbound default', async () => {
    open(PAGE);
    const row = (await screen.findByRole('link', { name: 'WH1' })).closest('tr') as HTMLElement;
    expect(within(row).getByText('Inbound default')).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'WH3' })).toBeInTheDocument();
    expect(calls.map((c) => c.search.get('page'))).toEqual(['0', '1', '2']);
    expect(calls[0]?.search.get('sort')).toBe('code,asc');
  });

  it('filters by status', async () => {
    open(`${PAGE}?status=inactive`);
    expect(await screen.findByRole('link', { name: 'WH3' })).toBeInTheDocument();
    expect(screen.queryByRole('link', { name: 'WH1' })).not.toBeInTheDocument();
  });

  it('shows one page of the loaded warehouses', async () => {
    stored = Array.from({ length: 12 }, (_, i) => ({ ...MAIN, id: `id-${i}`, code: `C${i}` }));
    open(`${PAGE}?page=2&size=10`);
    expect(await screen.findByRole('link', { name: 'C11' })).toBeInTheDocument();
    expect(screen.queryByRole('link', { name: 'C9' })).not.toBeInTheDocument();
  });

  it('is for admins only', async () => {
    open(PAGE, 'WAREHOUSE_MANAGER');
    expect(await screen.findByRole('heading', { name: 'Access denied' })).toBeInTheDocument();
  });
});

describe('warehouse actions (UC-WAREHOUSE-004, UC-WAREHOUSE-005)', () => {
  it('explains why the inbound default cannot be deactivated', async () => {
    open(`${PAGE}/${MAIN.id}`);
    expect(await screen.findByText('Street 1, 35000 Izmir, TR')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Make inbound default' })).not.toBeInTheDocument();
    await click('Deactivate');
    expect(await screen.findByText(/Make another warehouse the default first/)).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Confirm' })).toBeDisabled();
  });

  it.each([
    ['Deactivate', SECOND, 'deactivate', { active: false }, 'Inactive'],
    ['Reactivate', CLOSED, 'reactivate', { active: true }, 'Active'],
    [
      'Make inbound default',
      SECOND,
      'make-default-for-inbound',
      { defaultForInbound: true },
      'Inbound default',
    ],
  ])('%s sends the version shown', async (button, warehouse, path, change, badge) => {
    write = () => {
      const changed = { ...warehouse, ...change, version: 5 };
      stored = stored.map((w) => (w.id === warehouse.id ? changed : w));
      return { body: changed };
    };
    open(`${PAGE}/${warehouse.id}`);
    await click(button);
    await click('Confirm');
    expect(await screen.findByText(badge)).toBeInTheDocument();
    expect(sent()).toMatchObject([
      { path: `${API}/${warehouse.id}/${path}`, body: { version: 4 } },
    ]);
    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
  });

  it('shows a refused action', async () => {
    write = () => problem(422, 'WAREHOUSE_INACTIVE');
    open(`${PAGE}/${SECOND.id}`);
    await click('Make inbound default');
    await click('Confirm');
    expect(await screen.findByText(/This warehouse is deactivated/)).toBeInTheDocument();
  });

  it('says so when someone else was faster', async () => {
    write = () => {
      stored = [{ ...SECOND, active: false, version: 5 }];
      return problem(409, 'CONCURRENT_MODIFICATION');
    };
    open(`${PAGE}/${SECOND.id}`);
    await click('Deactivate');
    await click('Confirm');
    expect(await screen.findByText(/Someone else already did this/)).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Confirm' })).toBeDisabled();
  });

  it('shows an unknown warehouse as an error', async () => {
    open(`${PAGE}/unknown`);
    expect(await screen.findByText(/could not find/)).toBeInTheDocument();
  });
});

describe('warehouse form (UC-WAREHOUSE-001, UC-WAREHOUSE-003)', () => {
  const type = async (label: RegExp, value: string) =>
    fireEvent.change(await screen.findByLabelText(label), { target: { value } });
  const choose = async (label: RegExp, option: string) => {
    const input = screen.getByRole('combobox', { name: label });
    await userEvent.click(input);
    fireEvent.change(input, { target: { value: option } });
    await userEvent.click(await screen.findByText(option));
  };
  async function fillIn() {
    await type(/^Code/, 'wh-9');
    await type(/^Name/, ' North ');
    await type(/^Street and number/, 'Road 2');
    await type(/^City/, 'Berlin');
    await choose(/^Country/, 'Germany');
    await choose(/^Time zone/, 'Europe/Berlin');
  }

  it('creates a warehouse', async () => {
    write = () => ({ status: 201, body: MAIN });
    open(`${PAGE}/new`);
    await fillIn();
    await click('Create warehouse');
    expect(await screen.findByRole('heading', { name: 'Main' })).toBeInTheDocument();
    expect(sent()).toHaveLength(1);
    expect(sent()[0]?.key).toMatch(/^[0-9a-f-]{36}$/);
    expect(sent()[0]?.body).toEqual({
      code: 'WH-9',
      name: 'North',
      address: { line1: 'Road 2', city: 'Berlin', country: 'DE' },
      timeZone: 'Europe/Berlin',
      dayStartTime: '06:00',
    });
  });

  it('checks the fields and shows a code that is taken at the field', async () => {
    write = () => problem(409, 'DUPLICATE_WAREHOUSE_CODE');
    open(`${PAGE}/new`);
    await type(/^Code/, '-x');
    await click('Create warehouse');
    expect(screen.getByText(/Use 1 to 32 letters/)).toBeInTheDocument();
    expect(screen.getByText('Select a time zone')).toBeInTheDocument();
    expect(sent()).toHaveLength(0);
    await fillIn();
    await click('Create warehouse');
    expect(await screen.findByText('A warehouse with this code already exists.')).toBeVisible();
    expect(screen.queryByText('The warehouse was not saved')).not.toBeInTheDocument();
  });

  it('says so when the reload after a conflict fails', async () => {
    write = () => {
      stored = [];
      return problem(409, 'CONCURRENT_MODIFICATION');
    };
    open(`${PAGE}/${MAIN.id}/edit`);
    await type(/^Name/, 'Mine');
    await click('Save changes');
    await click('Discard my changes and reload');
    expect(await screen.findByText(/could not be loaded/)).toBeInTheDocument();
    expect(screen.getByLabelText(/^Name/)).toHaveValue('Mine');
  });

  it('saves changes without the code and reloads after a conflict', async () => {
    write = () => {
      stored = [{ ...MAIN, name: 'Changed by others', version: 5 }];
      return problem(409, 'CONCURRENT_MODIFICATION');
    };
    open(`${PAGE}/${MAIN.id}/edit`);
    expect(await screen.findByLabelText(/^Code/)).toBeDisabled();
    await type(/^Name/, 'Mine');
    await click('Save changes');
    await click('Discard my changes and reload');
    await waitFor(() => expect(screen.getByLabelText(/^Name/)).toHaveValue('Changed by others'));
    write = () => ({ body: { ...MAIN, version: 6 } });
    await type(/^Start of day/, '08:15');
    await click('Save changes');
    await waitFor(() => expect(sent()).toHaveLength(2));
    expect(sent()[1]).toMatchObject({ method: 'PUT', path: `${API}/${MAIN.id}` });
    expect(sent()[1]?.body).toEqual({
      name: 'Changed by others',
      address: MAIN.address,
      timeZone: 'Europe/Istanbul',
      dayStartTime: '08:15',
      version: 5,
    });
  });
});
