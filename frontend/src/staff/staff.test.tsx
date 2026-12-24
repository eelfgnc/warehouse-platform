import { MantineProvider } from '@mantine/core';
import { Notifications, notifications } from '@mantine/notifications';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { act, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { useAuth } from 'react-oidc-context';
import { createMemoryRouter, RouterProvider } from 'react-router-dom';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { AppRoutes } from '../routes';
import { fakeAuth } from '../test/auth';
import { theme } from '../theme';
import type { StaffMember } from './types';

vi.mock('react-oidc-context', () => ({ useAuth: vi.fn(), hasAuthParams: () => false }));

const API = '/api/v1/staff-members';
const ADMIN = '/admin/staff';
const MANAGER = '/warehouse/manager/staff';
const PASSWORD = 'Zx9-SECRET-one-time-password';
const WH1 = '0198c0de-0000-7000-8000-000000000001';
const ID = '0198c0de-0000-7000-8000-0000000000a1';

const warehouse = (id: string, code: string, active = true) => ({
  id,
  code,
  name: `Warehouse ${code}`,
  address: { line1: 'Street 1', city: 'Izmir', postalCode: '35000', country: 'TR' },
  timeZone: 'Europe/Istanbul',
  dayStartTime: '06:00',
  defaultForInbound: false,
  active,
  createdAt: '2026-12-01T10:00:00.000Z',
  updatedAt: '2026-12-01T10:00:00.000Z',
  version: 0,
});

const MEMBER: StaffMember = {
  id: ID,
  username: 'ada',
  firstName: 'Ada',
  lastName: 'Lovelace',
  email: 'ada@example.com',
  role: 'WAREHOUSE_WORKER',
  status: 'ACTIVE',
  warehouseIds: [WH1],
  keycloakSyncStatus: 'SYNCED',
  createdAt: '2026-12-01T10:00:00.000Z',
  updatedAt: '2026-12-01T10:00:00.000Z',
  lastSyncedAt: '2026-12-01T10:00:00.000Z',
  version: 1,
};
const CREATED = { ...MEMBER, temporaryPassword: PASSWORD };

interface Call {
  method: string;
  path: string;
  search: URLSearchParams;
  body: unknown;
  key: string | null;
}
type Reply = { status?: number; body: unknown } | 'network';
const problem = (status: number, code: string, errors?: object[]): Reply => ({
  status,
  body: { status, code, title: code, errors },
});
const page = (content: unknown[]) => ({
  body: {
    content,
    page: { number: 0, size: 20, totalElements: content.length, totalPages: content.length && 1 },
  },
});

const calls: Call[] = [];
let warehouses: ReturnType<typeof warehouse>[];
let list: () => Reply;
let detail: () => Reply;
let write: () => Reply;
let gate: Promise<void> | undefined;

beforeEach(() => {
  calls.length = 0;
  warehouses = [warehouse(WH1, 'WH1'), warehouse('closed-id', 'OLD', false)];
  list = () => page([MEMBER]);
  detail = () => ({ body: MEMBER });
  write = () => ({ status: 201, body: CREATED });
  gate = undefined;
  vi.stubGlobal('fetch', async (request: Request) => {
    const url = new URL(request.url);
    const text = await request.text();
    calls.push({
      method: request.method,
      path: url.pathname,
      search: url.searchParams,
      body: text ? JSON.parse(text) : undefined,
      key: request.headers.get('Idempotency-Key'),
    });
    if (request.method !== 'GET') await gate;
    let reply: Reply;
    if (url.pathname === '/api/v1/warehouses') reply = page(warehouses);
    else if (request.method !== 'GET') reply = write();
    else reply = url.pathname === API ? list() : detail();
    if (reply === 'network') throw new TypeError('Failed to fetch');
    return new Response(JSON.stringify(reply.body), {
      status: reply.status ?? 200,
      headers: { 'Content-Type': 'application/json' },
    });
  });
});

afterEach(() => {
  act(() => notifications.clean());
  vi.restoreAllMocks();
  vi.unstubAllGlobals();
});

function open(path: string, role = 'ADMIN') {
  vi.mocked(useAuth).mockReturnValue(fakeAuth({ roles: [role] }));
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
  return { client, router };
}

const lastList = () => calls.filter((c) => c.path === API).at(-1)?.search ?? new URLSearchParams();
const posts = () => calls.filter((c) => c.method === 'POST');
const click = async (name: string) => userEvent.click(await screen.findByRole('button', { name }));
const hold = () => {
  let release = () => {};
  gate = new Promise((resolve) => (release = resolve));
  return () => release();
};

async function fill(overrides: { username?: string } = {}) {
  await userEvent.type(await screen.findByRole('textbox', { name: /First name/ }), ' Ada ');
  await userEvent.type(screen.getByRole('textbox', { name: /Last name/ }), 'Lovelace');
  await userEvent.type(
    screen.getByRole('textbox', { name: /Username/ }),
    overrides.username ?? 'Ada',
  );
  await userEvent.type(screen.getByRole('textbox', { name: /E-mail/ }), 'Ada@Example.com');
  await userEvent.click(screen.getByRole('combobox', { name: /Role/ }));
  await userEvent.click(await screen.findByRole('option', { name: 'Warehouse worker' }));
  await userEvent.click(screen.getByRole('combobox', { name: /Warehouses/ }));
  await userEvent.click(await screen.findByRole('option', { name: 'WH1 - Warehouse WH1' }));
}

async function create() {
  await fill();
  await click('Create account');
}

/** Everything that outlives the dialog or leaves the screen. */
function kept(client: QueryClient, router: ReturnType<typeof open>['router']) {
  return JSON.stringify([
    client
      .getQueryCache()
      .getAll()
      .map((q) => [q.queryKey, q.state]),
    client
      .getMutationCache()
      .getAll()
      .map((m) => m.state),
    router.state.location,
    { ...localStorage },
    { ...sessionStorage },
  ]);
}

describe('staff list (UC-WAREHOUSE-011)', () => {
  it('shows role, warehouses, status and sync status, newest first', async () => {
    open(ADMIN);
    const row = (await screen.findByRole('link', { name: 'Ada Lovelace' })).closest(
      'tr',
    ) as HTMLElement;
    for (const text of ['ada', 'Warehouse worker', 'Active', 'In sync']) {
      expect(within(row).getByText(text)).toBeInTheDocument();
    }
    expect(await within(row).findByText('WH1')).toBeInTheDocument();
    const query = lastList();
    expect(query.get('sort')).toBe('createdAt,desc');
    expect(screen.getByRole('link', { name: 'Create staff member' })).toBeInTheDocument();
  });

  it('sends the filters of the address', async () => {
    open(`${ADMIN}?status=PROVISIONING&role=WAREHOUSE_MANAGER&warehouseId=${WH1}&q=ada`);
    await screen.findByRole('link', { name: 'Ada Lovelace' });
    const query = lastList();
    expect(query.get('status')).toBe('PROVISIONING');
    expect(query.get('role')).toBe('WAREHOUSE_MANAGER');
    expect(query.get('warehouseId')).toBe(WH1);
    expect(query.get('q')).toBe('ada');
  });

  it('has an empty state that clears the filters', async () => {
    list = () => page([]);
    const { router } = open(`${ADMIN}?status=INACTIVE`);
    await click('Clear filters');
    await waitFor(() => expect(router.state.location.search).toBe(''));
    expect(await screen.findByText('No staff members yet')).toBeInTheDocument();
  });

  it('shows a failure with a retry', async () => {
    list = () => problem(500, 'INTERNAL_ERROR');
    open(ADMIN);
    expect(await screen.findByText(/went wrong on our side/)).toBeInTheDocument();
    list = () => page([MEMBER]);
    await click('Try again');
    expect(await screen.findByRole('link', { name: 'Ada Lovelace' })).toBeInTheDocument();
  });

  it('is read only for managers, with their own detail pages', async () => {
    open(MANAGER, 'WAREHOUSE_MANAGER');
    const link = await screen.findByRole('link', { name: 'Ada Lovelace' });
    expect(link).toHaveAttribute('href', `${MANAGER}/${ID}`);
    expect(screen.queryByRole('link', { name: 'Create staff member' })).not.toBeInTheDocument();
  });

  it.each([
    [MANAGER, 'WAREHOUSE_WORKER'],
    [ADMIN, 'WAREHOUSE_MANAGER'],
    [`${ADMIN}/new`, 'WAREHOUSE_MANAGER'],
  ])('does not open %s for %s', async (path, role) => {
    open(path, role);
    expect(await screen.findByRole('heading', { name: 'Access denied' })).toBeInTheDocument();
    expect(calls.filter((c) => c.path === API)).toEqual([]);
  });
});

describe('staff detail (UC-WAREHOUSE-011)', () => {
  it('shows an admin the sync error of an unfinished account', async () => {
    detail = () => ({
      body: {
        ...MEMBER,
        status: 'PROVISIONING',
        keycloakSyncStatus: 'CREATE_PENDING',
        lastSyncedAt: null,
        lastErrorCode: 'USERNAME_TAKEN',
        lastErrorMessage: 'taken',
        attempts: 2,
      },
    });
    open(`${ADMIN}/${ID}`);
    expect(await screen.findByText(/Finish it with "Retry provisioning"/)).toBeInTheDocument();
    expect(screen.getByText('This username is already in use.')).toBeInTheDocument();
    expect(screen.getByText('USERNAME_TAKEN')).toBeInTheDocument();
    expect(screen.getByRole('row', { name: 'Attempts 2' })).toBeInTheDocument();
    expect(screen.getByRole('row', { name: 'Last synced Never' })).toBeInTheDocument();
  });

  it('shows a manager the sync status without error rows', async () => {
    open(`${MANAGER}/${ID}`, 'WAREHOUSE_MANAGER');
    expect(await screen.findByRole('heading', { name: 'Ada Lovelace' })).toBeInTheDocument();
    expect(await screen.findByText('WH1 - Warehouse WH1')).toBeInTheDocument();
    expect(screen.getByText('In sync')).toBeInTheDocument();
    expect(screen.queryByText(/Sync error/)).not.toBeInTheDocument();
    expect(screen.queryByText('Attempts')).not.toBeInTheDocument();
    expect(screen.queryByRole('link', { name: 'Edit' })).not.toBeInTheDocument();
    expect(
      screen.queryByRole('button', { name: /deactivate|reset|retry/i }),
    ).not.toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Back to staff' })).toHaveAttribute('href', MANAGER);
  });

  it('shows a member outside the scope as not found', async () => {
    detail = () => problem(404, 'RESOURCE_NOT_FOUND');
    open(`${MANAGER}/${ID}`, 'WAREHOUSE_MANAGER');
    expect(await screen.findByText(/could not find/)).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Back to staff' })).toBeInTheDocument();
  });
});

describe('staff creation (UC-WAREHOUSE-010)', () => {
  it('sends the values with a key and shows the password', async () => {
    open(`${ADMIN}/new`);
    await create();
    const dialog = await screen.findByRole('dialog', { name: 'One-time password' });
    expect(within(dialog).getByText(PASSWORD)).toBeInTheDocument();
    expect(within(dialog).getByText(/shown only once/)).toBeInTheDocument();
    expect(posts()).toMatchObject([
      {
        path: API,
        body: {
          firstName: 'Ada',
          lastName: 'Lovelace',
          username: 'ada',
          email: 'ada@example.com',
          role: 'WAREHOUSE_WORKER',
          warehouseIds: [WH1],
        },
      },
    ]);
    expect(posts()[0]?.key).toMatch(/^[0-9a-f-]{36}$/);
  });

  it('copies the password', async () => {
    const user = userEvent.setup();
    open(`${ADMIN}/new`);
    await create();
    await user.click(await screen.findByRole('button', { name: 'Copy password' }));
    expect(await screen.findByRole('button', { name: 'Copied' })).toBeInTheDocument();
    expect(await navigator.clipboard.readText()).toBe(PASSWORD);
  });

  it('says when copying fails', async () => {
    const user = userEvent.setup();
    open(`${ADMIN}/new`);
    await create();
    await screen.findByRole('dialog');
    vi.spyOn(navigator.clipboard, 'writeText').mockRejectedValue(new Error('denied'));
    await user.click(screen.getByRole('button', { name: 'Copy password' }));
    expect(await screen.findByText(/copy it by hand/)).toBeInTheDocument();
  });

  it('closes only on confirmation and keeps the password nowhere', async () => {
    const logged = (['log', 'info', 'warn', 'error', 'debug'] as const).map((level) =>
      vi.spyOn(console, level),
    );
    const { client, router } = open(`${ADMIN}/new`);
    await create();
    const dialog = await screen.findByRole('dialog', { name: 'One-time password' });
    expect(kept(client, router)).not.toContain(PASSWORD);

    await userEvent.keyboard('{Escape}');
    fireEvent.keyDown(dialog, { key: 'Escape' });
    const overlay = document.querySelector('.mantine-Modal-overlay') as HTMLElement;
    await userEvent.click(overlay);
    await userEvent.click(document.querySelector('.mantine-Modal-inner') as HTMLElement);
    expect(screen.getByText(PASSWORD)).toBeInTheDocument();
    expect(within(dialog).getAllByRole('button')).toHaveLength(2);

    await click('I have noted the password');
    await waitFor(() => expect(router.state.location.pathname).toBe(`${ADMIN}/${ID}`));
    expect(await screen.findByRole('heading', { name: 'Ada Lovelace' })).toBeInTheDocument();
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    expect(document.body.innerHTML).not.toContain(PASSWORD);
    expect(kept(client, router)).not.toContain(PASSWORD);
    expect(JSON.stringify(logged.map((spy) => spy.mock.calls))).not.toContain(PASSWORD);

    // coming back shows an empty form, not the password
    await act(() => router.navigate(`${ADMIN}/new`));
    expect(await screen.findByRole('textbox', { name: /Username/ })).toHaveValue('');
    expect(document.body.innerHTML).not.toContain(PASSWORD);
  });

  it('asks before the page with the password is left or reloaded', async () => {
    const { router } = open(`${ADMIN}/new`);
    await create();
    await screen.findByRole('dialog', { name: 'One-time password' });
    const unload = new Event('beforeunload', { cancelable: true });
    window.dispatchEvent(unload);
    expect(unload.defaultPrevented).toBe(true);

    await act(() => router.navigate(ADMIN));
    expect(await screen.findByText(/shown only now/)).toBeInTheDocument();
    await click('Stay on this page');
    expect(router.state.location.pathname).toBe(`${ADMIN}/new`);
    expect(screen.getByText(PASSWORD)).toBeInTheDocument();

    await act(() => router.navigate(ADMIN));
    await click('Leave');
    await waitFor(() => expect(router.state.location.pathname).toBe(ADMIN));
    expect(document.body.innerHTML).not.toContain(PASSWORD);
  });

  it('sends once and disables the fields while saving', async () => {
    const release = hold();
    open(`${ADMIN}/new`);
    await create();
    for (const name of [/First name/, /Username/, /E-mail/]) {
      expect(screen.getByRole('textbox', { name })).toBeDisabled();
    }
    expect(screen.getByRole('combobox', { name: /Role/ })).toBeDisabled();
    expect(screen.getByRole('combobox', { name: /Warehouses/ })).toBeDisabled();
    fireEvent.submit(
      screen.getByRole('textbox', { name: /Username/ }).closest('form') as HTMLFormElement,
    );
    release();
    await screen.findByRole('dialog');
    expect(posts()).toHaveLength(1);
  });

  it('does not redirect or show the password after the form was left', async () => {
    const release = hold();
    const { client, router } = open(`${ADMIN}/new`);
    await create();
    await userEvent.click(screen.getByRole('link', { name: 'Cancel' }));
    expect(await screen.findByText(/still being created/)).toBeInTheDocument();
    await click('Leave');
    await waitFor(() => expect(router.state.location.pathname).toBe(ADMIN));
    release();
    expect(await screen.findByText(/ada was created, but you left/)).toBeInTheDocument();
    expect(router.state.location.pathname).toBe(ADMIN);
    expect(document.body.innerHTML).not.toContain(PASSWORD);
    expect(kept(client, router)).not.toContain(PASSWORD);
  });

  it('updates the question when the request ends while it is open', async () => {
    const release = hold();
    write = () => problem(503, 'IDENTITY_PROVIDER_UNAVAILABLE');
    open(`${ADMIN}/new`);
    await create();
    await userEvent.click(screen.getByRole('link', { name: 'Cancel' }));
    expect(await screen.findByText(/still being created/)).toBeInTheDocument();
    release();
    expect(await screen.findByText(/request has finished/)).toBeInTheDocument();
    await click('Stay on this page');
    expect(screen.getByText(/status Provisioning and there is no/)).toBeInTheDocument();
  });

  it.each([
    [problem(500, 'INTERNAL_ERROR'), /ada: We could not confirm/],
    [problem(409, 'EMAIL_TAKEN'), /ada: The account was not created/],
    [
      problem(503, 'IDENTITY_PROVIDER_UNAVAILABLE'),
      /ada: The staff member was saved, but the sign-in account is not finished/,
    ],
  ])('reports a failure after the form was left (%#)', async (reply, message) => {
    const release = hold();
    write = () => reply;
    const { router } = open(`${ADMIN}/new`);
    await create();
    await userEvent.click(screen.getByRole('link', { name: 'Cancel' }));
    await click('Leave');
    await waitFor(() => expect(router.state.location.pathname).toBe(ADMIN));
    release();
    expect(await screen.findByText(message)).toBeInTheDocument();
  });

  it('explains a replay that carries no password', async () => {
    write = () => 'network';
    open(`${ADMIN}/new`);
    await create();
    expect(
      await screen.findByText('We could not confirm that the account was created'),
    ).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Look in the staff list' })).toHaveAttribute(
      'href',
      `${ADMIN}?q=ada`,
    );
    write = () => ({ status: 201, body: MEMBER });
    await click('Create account');
    expect(await screen.findByText(/cannot be shown again. The person cannot/)).toBeInTheDocument();
    expect(screen.getByText(/new password is set with "Reset password"/)).toBeInTheDocument();
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'View staff member' })).toHaveAttribute(
      'href',
      `${ADMIN}/${ID}`,
    );
    expect(posts()[0]?.key).toBe(posts()[1]?.key);
  });

  it('uses a new key for changed content', async () => {
    write = () => problem(503, 'SERVICE_UNAVAILABLE');
    open(`${ADMIN}/new`);
    await create();
    expect(await screen.findByText(/could not confirm/)).toBeInTheDocument();
    await userEvent.type(screen.getByRole('textbox', { name: /Last name/ }), 'x');
    await click('Create account');
    await waitFor(() => expect(posts()).toHaveLength(2));
    expect(posts()[0]?.key).not.toBe(posts()[1]?.key);
  });

  it('explains a 503 of the sign-in service and where to finish the account', async () => {
    write = () => problem(503, 'IDENTITY_PROVIDER_UNAVAILABLE');
    open(`${ADMIN}/new`);
    await create();
    expect(await screen.findByText(/status Provisioning and there is no/)).toBeInTheDocument();
    expect(screen.getByText(/finish the account with "Retry provisioning"/)).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /retry|create account/i })).not.toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Show in the staff list' })).toHaveAttribute(
      'href',
      `${ADMIN}?q=ada`,
    );
  });

  it.each([
    ['USERNAME_TAKEN', /Username/, 'This username is already in use.', 'ada'],
    ['EMAIL_TAKEN', /E-mail/, 'This e-mail address is already in use.', 'ada%40example.com'],
  ])('shows %s on its field and where to look', async (code, field, message, q) => {
    write = () => problem(409, code);
    open(`${ADMIN}/new`);
    await create();
    expect(await screen.findByRole('link', { name: 'Look in the staff list' })).toHaveAttribute(
      'href',
      `${ADMIN}?q=${q}`,
    );
    expect(screen.getByRole('textbox', { name: field })).toHaveAccessibleDescription(
      new RegExp(message),
    );
    expect(screen.getByText(/trying again here cannot finish that account/)).toBeInTheDocument();
  });

  it('maps errors[] to the fields', async () => {
    write = () =>
      problem(422, 'VALIDATION_FAILED', [{ field: 'firstName', message: 'No control characters' }]);
    open(`${ADMIN}/new`);
    await create();
    expect(await screen.findByText('No control characters')).toBeInTheDocument();
    expect(screen.queryByRole('alert')).not.toBeInTheDocument();
  });

  it.each([
    [422, 'WAREHOUSE_INACTIVE', /warehouse is deactivated/],
    [404, 'RESOURCE_NOT_FOUND', /could not find/],
  ])('shows %i %s and loads the warehouses again', async (status, code, message) => {
    write = () => problem(status, code);
    open(`${ADMIN}/new`);
    await create();
    expect(await screen.findByText(message)).toBeInTheDocument();
    await waitFor(() =>
      expect(calls.filter((c) => c.path === '/api/v1/warehouses')).toHaveLength(2),
    );
  });

  it('checks the input before sending', async () => {
    open(`${ADMIN}/new`);
    await userEvent.type(await screen.findByRole('textbox', { name: /Username/ }), 'a b');
    await click('Create account');
    for (const message of [
      'Enter the first name',
      'Enter the last name',
      'Use 3 to 255 letters, digits, dots, underscores or hyphens',
      'Enter a valid e-mail address',
      'Select a role',
      'Select at least one warehouse',
    ]) {
      expect(await screen.findByText(new RegExp(message, 'i'))).toBeInTheDocument();
    }
    expect(posts()).toEqual([]);
  });

  it('offers active warehouses only', async () => {
    open(`${ADMIN}/new`);
    await userEvent.click(await screen.findByRole('combobox', { name: /Warehouses/ }));
    expect(await screen.findByRole('option', { name: /WH1/ })).toBeInTheDocument();
    expect(screen.queryByRole('option', { name: /OLD/ })).not.toBeInTheDocument();
  });

  it('explains that an active warehouse is needed', async () => {
    warehouses = [];
    open(`${ADMIN}/new`);
    expect(await screen.findByText('No active warehouse')).toBeInTheDocument();
  });
});
