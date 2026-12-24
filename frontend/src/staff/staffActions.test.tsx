import { MantineProvider } from '@mantine/core';
import { Notifications, notifications } from '@mantine/notifications';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { act, render, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { useAuth } from 'react-oidc-context';
import { createMemoryRouter, RouterProvider } from 'react-router-dom';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { AppRoutes } from '../routes';
import { fakeAuth } from '../test/auth';
import { theme } from '../theme';
import type { StaffMember } from './types';

vi.mock('react-oidc-context', () => ({ useAuth: vi.fn(), hasAuthParams: () => false }));

const ID = '0198c0de-0000-7000-8000-0000000000a1';
const API = `/api/v1/staff-members/${ID}`;
const PAGE = `/admin/staff/${ID}`;
const PASSWORD = 'Zx9-SECRET-one-time-password';
const WH1 = '0198c0de-0000-7000-8000-000000000001';
const WH2 = '0198c0de-0000-7000-8000-000000000002';
const OLD = '0198c0de-0000-7000-8000-000000000003';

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

const ACTIVE: StaffMember = {
  id: ID,
  username: 'ada',
  firstName: 'Ada',
  lastName: 'Lovelace',
  email: 'ada@example.com',
  role: 'WAREHOUSE_WORKER',
  status: 'ACTIVE',
  warehouseIds: [WH1],
  keycloakSyncStatus: 'SYNCED',
  keycloakUserId: '0198c0de-0000-7000-8000-0000000000b1',
  createdAt: '2026-12-01T10:00:00.000Z',
  updatedAt: '2026-12-01T10:00:00.000Z',
  version: 3,
};
const UNFINISHED: StaffMember = {
  ...ACTIVE,
  status: 'PROVISIONING',
  keycloakSyncStatus: 'CREATE_PENDING',
  keycloakUserId: undefined,
};

interface Call {
  method: string;
  path: string;
  body: unknown;
  key: string | null;
}
type Reply = { status?: number; body: unknown } | 'network' | 'garbled';
const problem = (status: number, code: string, errors?: object[]): Reply => ({
  status,
  body: { status, code, title: code, errors },
});
const ok = (body: unknown): Reply => ({ body });

const calls: Call[] = [];
let member: StaffMember;
let write: () => Reply;
let gate: Promise<void> | undefined;

beforeEach(() => {
  calls.length = 0;
  member = ACTIVE;
  write = () => ok(member);
  gate = undefined;
  vi.stubGlobal('fetch', async (request: Request) => {
    const { pathname } = new URL(request.url);
    const text = await request.text();
    if (request.method !== 'GET') {
      calls.push({
        method: request.method,
        path: pathname,
        body: text ? JSON.parse(text) : undefined,
        key: request.headers.get('Idempotency-Key'),
      });
      await gate;
    }
    let reply: Reply;
    if (pathname === '/api/v1/warehouses') {
      const content = [warehouse(WH1, 'WH1'), warehouse(WH2, 'WH2'), warehouse(OLD, 'OLD', false)];
      reply = ok({ content, page: { number: 0, size: 100, totalElements: 3, totalPages: 1 } });
    } else if (request.method !== 'GET') reply = write();
    else reply = ok(member);
    if (reply === 'network') throw new TypeError('Failed to fetch');
    return new Response(reply === 'garbled' ? `${PASSWORD}{` : JSON.stringify(reply.body), {
      status: reply === 'garbled' ? 200 : (reply.status ?? 200),
      headers: { 'Content-Type': 'application/json' },
    });
  });
});

afterEach(() => {
  act(() => notifications.clean());
  vi.restoreAllMocks();
  vi.unstubAllGlobals();
});

function open(path = PAGE, role = 'ADMIN') {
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

const click = async (name: string) => userEvent.click(await screen.findByRole('button', { name }));
const textbox = (name: RegExp) => screen.getByRole('textbox', { name });
const dialog = (name: string | RegExp) => screen.findByRole('dialog', { name });
const hold = () => {
  let release = () => {};
  gate = new Promise((resolve) => (release = resolve));
  return () => release();
};
const button = (name: string) => screen.queryByRole('button', { name });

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

describe('offered actions', () => {
  it.each([
    ['ACTIVE', ACTIVE, ['Reset password', 'Retry provisioning', 'Deactivate']],
    ['PROVISIONING', UNFINISHED, ['Retry provisioning', 'Deactivate']],
    [
      'INACTIVE with an account',
      { ...ACTIVE, status: 'INACTIVE' },
      ['Retry provisioning', 'Reactivate'],
    ],
    ['INACTIVE without an account', { ...UNFINISHED, status: 'INACTIVE' }, ['Reactivate']],
  ])('fit the state: %s', async (_, state, expected) => {
    member = state as StaffMember;
    open();
    await screen.findByRole('link', { name: 'Edit' });
    const all = ['Reset password', 'Retry provisioning', 'Deactivate', 'Reactivate'];
    expect(all.filter((name) => button(name))).toEqual(expected);
  });

  it.each([`${PAGE}/edit`, `${PAGE}/warehouses`])('keeps %s from managers', async (path) => {
    open(path, 'WAREHOUSE_MANAGER');
    expect(await screen.findByRole('heading', { name: 'Access denied' })).toBeInTheDocument();
  });
});

describe('editing (UC-WAREHOUSE-012)', () => {
  const save = () => click('Save');
  const ready = () => screen.findByRole('textbox', { name: /First name/ });

  it('sends the values with the version and returns to the member', async () => {
    const { router } = open(`${PAGE}/edit`);
    await ready();
    expect(textbox(/Username/)).toBeDisabled();
    await userEvent.clear(textbox(/E-mail/));
    await userEvent.type(textbox(/E-mail/), 'Ada@New.example.com');
    write = () => ok({ ...member, email: 'ada@new.example.com', version: 4 });
    await save();
    await waitFor(() => expect(router.state.location.pathname).toBe(PAGE));
    expect(calls).toMatchObject([
      {
        method: 'PUT',
        path: API,
        body: {
          firstName: 'Ada',
          lastName: 'Lovelace',
          username: 'ada',
          email: 'ada@new.example.com',
          role: 'WAREHOUSE_WORKER',
          version: 3,
        },
      },
    ]);
  });

  it('allows a new username while provisioning', async () => {
    member = UNFINISHED;
    write = () => problem(409, 'USERNAME_TAKEN');
    open(`${PAGE}/edit`);
    await ready();
    expect(textbox(/Username/)).toBeEnabled();
    await userEvent.type(textbox(/Username/), '2');
    await save();
    await waitFor(() => expect(textbox(/Username/)).toHaveAccessibleDescription(/already in use/));
    expect(calls[0]?.body).toMatchObject({ username: 'ada2' });
  });

  it.each([
    [problem(409, 'EMAIL_TAKEN'), /This e-mail address is already in use/],
    [
      problem(422, 'VALIDATION_FAILED', [{ field: 'firstName', message: 'No control characters' }]),
      /No control characters/,
    ],
    [problem(404, 'RESOURCE_NOT_FOUND'), /could not find/],
    ['network' as const, /could not reach the server/],
  ])('shows the failure (%#)', async (reply, message) => {
    write = () => reply;
    open(`${PAGE}/edit`);
    await ready();
    await save();
    expect((await screen.findAllByText(message))[0]).toBeInTheDocument();
  });

  it('reloads the data after a conflict', async () => {
    write = () => problem(409, 'CONCURRENT_MODIFICATION');
    open(`${PAGE}/edit`);
    await ready();
    await save();
    expect(await screen.findByText(/changed in the meantime/)).toBeInTheDocument();
    member = { ...ACTIVE, firstName: 'Augusta', version: 4 };
    await click('Reload the data');
    await waitFor(() => expect(textbox(/First name/)).toHaveValue('Augusta'));
    expect(screen.queryByRole('alert')).not.toBeInTheDocument();
  });

  it('shows a loading failure with a retry and a way back', async () => {
    vi.stubGlobal(
      'fetch',
      async () =>
        new Response('{"status":404,"code":"RESOURCE_NOT_FOUND"}', {
          status: 404,
          headers: { 'Content-Type': 'application/json' },
        }),
    );
    open(`${PAGE}/edit`);
    expect(await screen.findByText(/could not find/)).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Back to staff' })).toBeInTheDocument();
  });

  it('reports a failure that arrives after the page was left', async () => {
    const release = hold();
    write = () => problem(500, 'INTERNAL_ERROR');
    const { router } = open(`${PAGE}/edit`);
    await ready();
    await save();
    await userEvent.click(screen.getByRole('link', { name: 'Cancel' }));
    release();
    expect(await screen.findByText(/ada: we could not confirm the change/)).toBeInTheDocument();
    expect(router.state.location.pathname).toBe(PAGE);
  });
});

describe('warehouses (UC-WAREHOUSE-013)', () => {
  const select = () => screen.findByRole('combobox', { name: /Warehouses/ });

  it('replaces the set, offering active warehouses only', async () => {
    const { router } = open(`${PAGE}/warehouses`);
    await userEvent.click(await select());
    expect(screen.queryByRole('option', { name: /OLD/ })).not.toBeInTheDocument();
    await userEvent.click(await screen.findByRole('option', { name: 'WH2 - Warehouse WH2' }));
    await click('Save');
    await waitFor(() => expect(router.state.location.pathname).toBe(PAGE));
    expect(calls).toMatchObject([
      { method: 'PUT', path: `${API}/warehouses`, body: { warehouseIds: [WH1, WH2], version: 3 } },
    ]);
  });

  it('keeps a membership of a deactivated warehouse', async () => {
    member = { ...ACTIVE, warehouseIds: [OLD] };
    open(`${PAGE}/warehouses`);
    await userEvent.click(await select());
    expect(
      await screen.findByRole('option', { name: 'OLD - Warehouse OLD (deactivated)' }),
    ).toBeInTheDocument();
  });

  it('requires one warehouse', async () => {
    open(`${PAGE}/warehouses`);
    await userEvent.click(await select());
    await userEvent.click(await screen.findByRole('option', { name: 'WH1 - Warehouse WH1' }));
    await click('Save');
    expect(await screen.findByText('Select at least one warehouse')).toBeInTheDocument();
    expect(calls).toEqual([]);
  });

  it('explains a deactivated warehouse', async () => {
    write = () => problem(422, 'WAREHOUSE_INACTIVE');
    open(`${PAGE}/warehouses`);
    await select();
    await click('Save');
    expect(await screen.findByText(/warehouse is deactivated/)).toBeInTheDocument();
  });
});

describe('deactivate and reactivate (UC-WAREHOUSE-014)', () => {
  it('deactivates after a confirmation, with version and key', async () => {
    open();
    await click('Deactivate');
    const box = await dialog('Deactivate ada');
    expect(within(box).getByText(/can no longer sign in/)).toBeInTheDocument();
    write = () => ok((member = { ...ACTIVE, status: 'INACTIVE', version: 4 }));
    await click('Deactivate account');
    expect(await screen.findByText('ada was deactivated.')).toBeInTheDocument();
    expect(await screen.findByRole('button', { name: 'Reactivate' })).toBeInTheDocument();
    expect(calls).toMatchObject([{ path: `${API}/deactivate`, body: { version: 3 } }]);
    expect(calls[0]?.key).toMatch(/^[0-9a-f-]{36}$/);
  });

  it('reactivates, saying what an unfinished account needs', async () => {
    member = { ...UNFINISHED, status: 'INACTIVE' };
    open();
    await click('Reactivate');
    expect(await screen.findByText(/back to the status Provisioning/)).toBeInTheDocument();
    write = () => ok((member = { ...UNFINISHED, version: 4 }));
    await click('Reactivate account');
    expect(await screen.findByText('ada was reactivated.')).toBeInTheDocument();
    expect(calls[0]?.path).toBe(`${API}/reactivate`);
  });

  it('repeats an unconfirmed request under the same key', async () => {
    write = () => 'network';
    open();
    await click('Deactivate');
    await click('Deactivate account');
    expect(await screen.findByText(/could not confirm/)).toBeInTheDocument();
    await click('Deactivate account');
    await waitFor(() => expect(calls).toHaveLength(2));
    expect(calls[0]?.key).toBe(calls[1]?.key);
  });

  it('says when there is nothing left to do', async () => {
    write = () => {
      member = { ...ACTIVE, status: 'INACTIVE', version: 4 };
      return problem(409, 'INVALID_STATE_TRANSITION');
    };
    open();
    await click('Deactivate');
    await click('Deactivate account');
    expect(await screen.findByText(/already deactivated/)).toBeInTheDocument();
    expect(button('Deactivate account')).toBeDisabled();
  });

  it('does not act on data the admin has not seen', async () => {
    write = () => {
      member = { ...ACTIVE, firstName: 'Augusta', version: 4 };
      return problem(409, 'CONCURRENT_MODIFICATION');
    };
    open();
    await click('Deactivate');
    await click('Deactivate account');
    expect(await screen.findByText(/Close this dialog and check/)).toBeInTheDocument();
    expect(button('Deactivate account')).toBeDisabled();
  });
});

describe('password reset (UC-WAREHOUSE-015)', () => {
  const answer = () => ok({ staffMemberId: ID, temporaryPassword: PASSWORD });
  const start = async () => {
    await click('Reset password');
    await click('Set a new password');
  };

  it('shows the password once and keeps it nowhere', async () => {
    const logged = (['log', 'info', 'warn', 'error', 'debug'] as const).map((level) =>
      vi.spyOn(console, level),
    );
    write = answer;
    const { client, router } = open();
    await start();
    const box = await dialog('One-time password');
    expect(within(box).getByText(PASSWORD)).toBeInTheDocument();
    expect(calls).toMatchObject([{ path: `${API}/reset-password` }]);
    expect(calls[0]?.key).toBeTruthy();
    expect(kept(client, router)).not.toContain(PASSWORD);

    await act(() => router.navigate('/admin/staff'));
    expect(await screen.findByText(/shown only now/)).toBeInTheDocument();
    await click('Stay on this page');
    await click('I have noted the password');
    await waitFor(() => expect(document.body.innerHTML).not.toContain(PASSWORD));
    expect(kept(client, router)).not.toContain(PASSWORD);
    expect(JSON.stringify(logged.map((spy) => spy.mock.calls))).not.toContain(PASSWORD);
  });

  it('explains a replay and uses a new key afterwards', async () => {
    write = () => 'network';
    open();
    await start();
    expect(await screen.findByText(/Reset it again to get one/)).toBeInTheDocument();
    write = () => ok({ staffMemberId: ID });
    await click('Set a new password');
    expect(await screen.findByText(/already shown once/)).toBeInTheDocument();
    write = answer;
    await click('Set a new password');
    await dialog('One-time password');
    expect(calls[0]?.key).toBe(calls[1]?.key);
    expect(calls[2]?.key).not.toBe(calls[1]?.key);
  });

  it('asks to reset again after a 503, which may have changed the password', async () => {
    write = () => problem(503, 'IDENTITY_PROVIDER_UNAVAILABLE');
    open();
    await start();
    expect(await screen.findByText(/sign-in service is unavailable/)).toBeInTheDocument();
    expect(screen.getByText(/may have been changed all the same/)).toBeInTheDocument();
  });

  it('shows a refused reset', async () => {
    write = () => problem(409, 'INVALID_STATE_TRANSITION');
    open();
    await start();
    expect(await screen.findByText(/not possible in the current state/)).toBeInTheDocument();
  });

  it('does not quote an unreadable answer', async () => {
    write = () => 'garbled';
    const { client, router } = open();
    await start();
    expect(await screen.findByText(/Reset it again/)).toBeInTheDocument();
    expect(document.body.innerHTML).not.toContain(PASSWORD);
    expect(kept(client, router)).not.toContain(PASSWORD);
  });

  it('keeps the password out of everything after the page was left', async () => {
    const release = hold();
    write = answer;
    const { client, router } = open();
    await start();
    await act(() => router.navigate('/admin/staff/new'));
    expect(await screen.findByText(/still running/)).toBeInTheDocument();
    await click('Leave');
    release();
    expect(await screen.findByText(/you left before the one-time password/)).toBeInTheDocument();
    expect(document.body.innerHTML).not.toContain(PASSWORD);
    expect(kept(client, router)).not.toContain(PASSWORD);
  });
});

describe('provisioning retry (UC-WAREHOUSE-016)', () => {
  const start = async () => {
    await click('Retry provisioning');
    await click('Confirm');
  };
  const finished: StaffMember = { ...ACTIVE, version: 4 };

  it('creates the account and shows its password', async () => {
    member = UNFINISHED;
    write = () => ok({ ...(member = finished), temporaryPassword: PASSWORD });
    const { client, router } = open();
    await start();
    expect(within(await dialog('One-time password')).getByText(PASSWORD)).toBeInTheDocument();
    expect(calls).toMatchObject([{ path: `${API}/retry-provisioning` }]);
    expect(kept(client, router)).not.toContain(PASSWORD);
    await click('I have noted the password');
    await waitFor(() => expect(document.body.innerHTML).not.toContain(PASSWORD));
    expect(await screen.findByRole('button', { name: 'Reset password' })).toBeInTheDocument();
  });

  it('queues the sync of a linked account without a password', async () => {
    open();
    await start();
    expect(await screen.findByText(/account sync was queued/)).toBeInTheDocument();
    expect(screen.queryByRole('dialog', { name: 'One-time password' })).not.toBeInTheDocument();
  });

  it('points to the reset when the password was lost', async () => {
    member = UNFINISHED;
    write = () => {
      member = finished;
      return 'network';
    };
    open();
    await start();
    expect(await screen.findByText(/in an answer that got lost/)).toBeInTheDocument();
    expect(button('Confirm')).toBeDisabled();
  });

  it('explains a replay without a password', async () => {
    member = UNFINISHED;
    write = () => ok(finished);
    open();
    await start();
    expect(await screen.findByText(/in an answer that got lost/)).toBeInTheDocument();
  });

  it.each([
    ['USERNAME_TAKEN', 409, /username is already in use/],
    ['EMAIL_TAKEN', 409, /e-mail address is already in use/],
  ])('offers to correct the data after %s', async (code, status, message) => {
    member = UNFINISHED;
    write = () => problem(status, code);
    open();
    await start();
    expect(await screen.findByText(message)).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Correct the data' })).toHaveAttribute(
      'href',
      `${PAGE}/edit`,
    );
  });

  it.each([
    [problem(503, 'IDENTITY_PROVIDER_UNAVAILABLE'), /not finished yet. You can safely/],
    [problem(409, 'CONCURRENT_MODIFICATION'), /Wait a moment and try again/],
    ['network' as const, /You can safely try again/],
  ])('says whether to try again (%#)', async (reply, message) => {
    member = UNFINISHED;
    write = () => reply;
    open();
    await start();
    expect(await screen.findByText(message)).toBeInTheDocument();
  });
});
