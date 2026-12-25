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
import { isSurelyPast, mayCoverToday } from './absenceDates';

vi.mock('react-oidc-context', () => ({ useAuth: vi.fn(), hasAuthParams: () => false }));

const ID = '0198c0de-0000-7000-8000-0000000000a1';
const STAFF = `/api/v1/staff-members/${ID}`;
const ABSENCES = `${STAFF}/absences`;
const MANAGER = `/warehouse/manager/staff/${ID}/absences`;
const NOTE = 'Family visit SECRET';

const MEMBER = {
  id: ID,
  username: 'ada',
  firstName: 'Ada',
  lastName: 'Lovelace',
  email: 'ada@example.com',
  role: 'WAREHOUSE_WORKER',
  status: 'ACTIVE',
  warehouseIds: ['w1'],
  keycloakSyncStatus: 'SYNCED',
  createdAt: '2026-12-01T10:00:00.000Z',
  updatedAt: '2026-12-01T10:00:00.000Z',
  version: 1,
};

const absence = (id: string, fromDate: string, toDate: string, note?: string) => ({
  id,
  staffMemberId: ID,
  fromDate,
  toDate,
  note,
  createdAt: '2026-12-01T10:00:00.000Z',
});
const PAST = absence('p1', '2020-03-01', '2020-03-05');
const FUTURE = absence('f1', '2099-03-01', '2099-03-05', NOTE);

interface Call {
  method: string;
  path: string;
  search: URLSearchParams;
  body: unknown;
  key: string | null;
}
type Reply = { status?: number; body?: unknown } | 'network';
const problem = (status: number, code: string, errors?: object[]): Reply => ({
  status,
  body: { status, code, title: code, errors },
});
const page = (content: unknown[], total = content.length): Reply => ({
  body: {
    content,
    page: { number: 0, size: 20, totalElements: total, totalPages: Math.ceil(total / 20) },
  },
});

const calls: Call[] = [];
let member: () => Reply;
let me: () => Reply;
let list: (search: URLSearchParams) => Reply;
let write: () => Reply;
let gate: Promise<void> | undefined;

beforeEach(() => {
  calls.length = 0;
  member = () => ({ body: MEMBER });
  me = () => ({ body: { ...MEMBER, warehouses: [] } });
  list = () => page([PAST, FUTURE]);
  write = () => ({ status: 201, body: FUTURE });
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
    if (request.method !== 'GET') reply = write();
    else if (url.pathname === ABSENCES) reply = list(url.searchParams);
    else if (url.pathname === '/api/v1/staff-members/me') reply = me();
    else if (url.pathname === STAFF) reply = member();
    else reply = page([]);
    if (reply === 'network') throw new TypeError('Failed to fetch');
    return new Response(reply.status === 204 ? null : JSON.stringify(reply.body), {
      status: reply.status ?? 200,
      headers: { 'Content-Type': 'application/json' },
    });
  });
});

afterEach(() => {
  act(() => notifications.clean());
  vi.restoreAllMocks();
  vi.unstubAllGlobals();
  vi.useRealTimers();
});

function open(path: string, role = 'WAREHOUSE_MANAGER') {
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

const writes = () => calls.filter((c) => c.method !== 'GET');
const lastList = () => calls.filter((c) => c.path === ABSENCES).at(-1)?.search;
const click = async (name: string | RegExp) =>
  userEvent.click(await screen.findByRole('button', { name }));
const dialog = () => screen.findByRole('dialog');
const hold = () => {
  let release = () => {};
  gate = new Promise((resolve) => (release = resolve));
  return () => release();
};

/** Opens the dialog and fills it; date inputs take a whole date at once. */
async function fill(from: string, to: string, note = '') {
  await userEvent.click(
    (await screen.findAllByRole('button', { name: 'Record absence' }))[0] as HTMLElement,
  );
  const box = within(await dialog());
  fireEvent.change(box.getByLabelText(/First day/), { target: { value: from } });
  fireEvent.change(box.getByLabelText(/^Last day/), { target: { value: to } });
  if (note) fireEvent.change(box.getByLabelText(/Note/), { target: { value: note } });
  return box;
}
type Box = Awaited<ReturnType<typeof fill>>;
const submit = (box: Box) => userEvent.click(box.getByRole('button', { name: 'Record absence' }));

describe('absence dates', () => {
  it('leaves what is past in some time zones only to the service', () => {
    vi.useFakeTimers();
    // 11:00 UTC: the 9th at UTC-12, the 11th at UTC+14
    vi.setSystemTime(new Date('2026-12-10T11:00:00Z'));
    expect(isSurelyPast('2026-12-08')).toBe(true);
    expect(isSurelyPast('2026-12-09')).toBe(false);
    expect(mayCoverToday('2026-12-11', '2026-12-12')).toBe(true);
    expect(mayCoverToday('2026-12-12', '2026-12-13')).toBe(false);
    expect(mayCoverToday('2026-12-01', '2026-12-08')).toBe(false);
  });
});

describe('absence list (UC-WAREHOUSE-019)', () => {
  it('shows the absences from the first day on, on the dates that were recorded', async () => {
    open(MANAGER);
    expect(await screen.findByText('Mar 1, 2099')).toBeInTheDocument();
    expect(screen.getByRole('heading', { name: 'Absences of Ada Lovelace' })).toBeInTheDocument();
    expect(screen.getByText('Mar 5, 2020')).toBeInTheDocument();
    expect(screen.getByText(NOTE)).toBeInTheDocument();
    expect(screen.getByText('Past')).toBeInTheDocument();
    expect(screen.getAllByRole('button', { name: /^Remove absence from/ })).toHaveLength(1);
    expect(lastList()?.get('sort')).toBe('fromDate,asc');
  });

  it('sends the dates of the filter as they are and can clear it', async () => {
    list = (search) => page(search.has('from') ? [] : [FUTURE]);
    open(`${MANAGER}?from=2026-12-01&to=2026-12-31`);
    expect(await screen.findByText('No absences in this period')).toBeInTheDocument();
    expect(lastList()?.get('from')).toBe('2026-12-01');
    expect(lastList()?.get('to')).toBe('2026-12-31');
    await click('Show all absences');
    expect(await screen.findByText('Mar 1, 2099')).toBeInTheDocument();
  });

  it('shows an empty state and an error that can be retried', async () => {
    list = () => problem(500, 'INTERNAL_ERROR');
    open(MANAGER);
    expect(await screen.findByRole('alert')).toHaveTextContent('Something went wrong on our side');
    list = () => page([]);
    await click('Try again');
    expect(await screen.findByText('No absences recorded')).toBeInTheDocument();
  });

  it('reports a member who cannot be found', async () => {
    member = () => problem(404, 'RESOURCE_NOT_FOUND');
    open(MANAGER);
    expect(await screen.findByRole('alert')).toHaveTextContent('could not find');
    expect(screen.getByRole('link', { name: 'Back to staff' })).toBeInTheDocument();
  });

  it('goes to the last page when the shown one is beyond it', async () => {
    list = (search) => page(search.get('page') === '0' ? [FUTURE] : [], 1);
    const { router } = open(`${MANAGER}?page=3`);
    expect(await screen.findByText('Mar 1, 2099')).toBeInTheDocument();
    expect(router.state.location.search).toBe('');
  });

  it('is reached from the page of the staff member', async () => {
    const { router } = open(`/admin/staff/${ID}`, 'ADMIN');
    await userEvent.click(await screen.findByRole('link', { name: 'Absences' }));
    expect(router.state.location.pathname).toBe(`/admin/staff/${ID}/absences`);
    expect(await screen.findByText('Mar 1, 2099')).toBeInTheDocument();
  });
});

describe('own absences of a worker', () => {
  it('reads them under the own staff record, without actions', async () => {
    open('/warehouse/absences', 'WAREHOUSE_WORKER');
    expect(await screen.findByText(NOTE)).toBeInTheDocument();
    expect(screen.getByRole('heading', { name: 'My absences' })).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /Remove|Record absence/ })).not.toBeInTheDocument();
  });

  it('says so to a user without a staff record', async () => {
    me = () => problem(404, 'RESOURCE_NOT_FOUND');
    open('/warehouse/absences', 'ADMIN');
    expect(await screen.findByText('You have no staff profile')).toBeInTheDocument();
  });

  it('can try again when the own record cannot be loaded', async () => {
    me = () => 'network';
    open('/warehouse/absences', 'WAREHOUSE_WORKER');
    expect(await screen.findByRole('alert')).toHaveTextContent('could not reach the server');
    me = () => ({ body: { ...MEMBER, warehouses: [] } });
    await click('Try again');
    expect(await screen.findByText(NOTE)).toBeInTheDocument();
  });
});

describe('record an absence (UC-WAREHOUSE-018)', () => {
  it('sends the dates and the note, and keeps the note out of address and messages', async () => {
    const { router } = open(MANAGER);
    const box = await fill('2099-04-01', '2099-04-03', `  ${NOTE}  `);
    await submit(box);
    expect(await screen.findByText(/Absence recorded: Apr 1, 2099/)).toBeInTheDocument();
    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
    expect(writes()[0]).toMatchObject({
      method: 'POST',
      path: ABSENCES,
      body: { fromDate: '2099-04-01', toDate: '2099-04-03', note: NOTE },
    });
    expect(writes()[0]?.key).toMatch(/^[0-9a-f-]{36}$/);
    expect(router.state.location.search).toBe('');
    for (const alert of document.querySelectorAll('.mantine-Notification-root')) {
      expect(alert).not.toHaveTextContent('SECRET');
    }
    // the list is read again
    expect(calls.filter((c) => c.path === ABSENCES).length).toBeGreaterThan(1);
  });

  it('checks the dates before sending', async () => {
    open(MANAGER);
    const box = await fill('', '');
    await submit(box);
    expect(box.getByText('Enter the first day')).toBeInTheDocument();
    expect(box.getByText('Enter the last day')).toBeInTheDocument();
    fireEvent.change(box.getByLabelText(/First day/), { target: { value: '2099-04-05' } });
    fireEvent.change(box.getByLabelText(/^Last day/), { target: { value: '2099-04-04' } });
    await submit(box);
    expect(box.getByText('The last day must not be before the first day')).toBeInTheDocument();
    // 2099-04-05 + 367 days
    fireEvent.change(box.getByLabelText(/^Last day/), { target: { value: '2100-04-07' } });
    await submit(box);
    expect(box.getByText(/at most 366 days/)).toBeInTheDocument();
    expect(writes()).toHaveLength(0);
  });

  it('says before recording what happens to tasks, and that the past stays', async () => {
    open(MANAGER);
    const today = new Date().toISOString().slice(0, 10);
    const box = await fill(today, today);
    expect(box.getByText('Tasks may move now')).toBeInTheDocument();
    fireEvent.change(box.getByLabelText(/First day/), { target: { value: '2020-01-01' } });
    fireEvent.change(box.getByLabelText(/^Last day/), { target: { value: '2020-01-02' } });
    expect(box.queryByText('Tasks may move now')).not.toBeInTheDocument();
    expect(box.getByText('This period is in the past')).toBeInTheDocument();
  });

  it('does not announce moving tasks for an account that is not active', async () => {
    member = () => ({ body: { ...MEMBER, status: 'INACTIVE' } });
    open(MANAGER);
    expect(await screen.findByText(/This account is not active/)).toBeInTheDocument();
    const today = new Date().toISOString().slice(0, 10);
    const box = await fill(today, today);
    expect(box.queryByText('Tasks may move now')).not.toBeInTheDocument();
  });

  it('shows an overlap on both dates and names the absence, also one not on the page', async () => {
    const hidden = absence('h1', '2099-06-01', '2099-06-10');
    list = (search) => page(search.has('from') ? [hidden] : [FUTURE]);
    write = () => problem(409, 'ABSENCE_OVERLAPS');
    open(MANAGER);
    const box = await fill('2099-06-05', '2099-06-07');
    await submit(box);
    expect(await box.findByText('Jun 1, 2099 to Jun 10, 2099')).toBeInTheDocument();
    for (const label of [/First day/, /^Last day/]) {
      expect(box.getByLabelText(label)).toHaveAccessibleDescription(/overlaps another absence/);
    }
    const asked = calls.filter((c) => c.path === ABSENCES && c.search.has('from')).at(-1)?.search;
    expect(asked?.get('from')).toBe('2099-06-05');
    expect(asked?.get('to')).toBe('2099-06-07');
  });

  it('maps the field errors of the service', async () => {
    write = () =>
      problem(422, 'VALIDATION_FAILED', [{ field: 'toDate', message: 'is too far away' }]);
    open(MANAGER);
    const box = await fill('2099-06-05', '2099-06-07');
    await submit(box);
    expect(await box.findByText('is too far away')).toBeInTheDocument();
    expect(box.queryByRole('alert')).not.toBeInTheDocument();
  });

  it('sends the same request again under the same key after a lost answer', async () => {
    write = () => 'network';
    open(MANAGER);
    const box = await fill('2099-06-05', '2099-06-07');
    await submit(box);
    expect(await box.findByRole('alert')).toHaveTextContent('We could not confirm');
    expect(box.getByRole('alert')).toHaveTextContent('not recorded twice');
    await submit(box);
    await waitFor(() => expect(writes()).toHaveLength(2));
    expect(writes()[1]?.key).toBe(writes()[0]?.key);

    // other content is another request
    write = () => ({ status: 201, body: FUTURE });
    fireEvent.change(box.getByLabelText(/^Last day/), { target: { value: '2099-06-08' } });
    await submit(box);
    await waitFor(() => expect(writes()).toHaveLength(3));
    expect(writes()[2]?.key).not.toBe(writes()[0]?.key);
  });

  it('does not offer to resend what was refused', async () => {
    write = () => problem(403, 'ACCESS_DENIED');
    open(MANAGER);
    const box = await fill('2099-06-05', '2099-06-07');
    await submit(box);
    expect(await box.findByRole('alert')).toHaveTextContent('The absence was not recorded');
    expect(box.getByRole('alert')).not.toHaveTextContent('twice');
  });

  it('reports a failure that arrives after the page was left, without the note', async () => {
    write = () => 'network';
    const release = hold();
    const { router } = open(MANAGER);
    const box = await fill('2099-06-05', '2099-06-07', NOTE);
    await submit(box);
    await act(() => router.navigate('/warehouse'));
    release();
    const message = await screen.findByText(/We could not confirm the absence of Ada Lovelace/);
    expect(message).not.toHaveTextContent('SECRET');
  });
});

describe('remove an absence (UC-WAREHOUSE-020)', () => {
  const remove = async () => {
    await click(/^Remove absence from Mar 1, 2099/);
    return within(await dialog());
  };
  const confirm = (box: Awaited<ReturnType<typeof remove>>) =>
    userEvent.click(box.getByRole('button', { name: 'Remove absence' }));

  it('removes after a confirmation', async () => {
    write = () => ({ status: 204 });
    open(MANAGER);
    const box = await remove();
    expect(box.getByText(/do not come back/)).toBeInTheDocument();
    expect(writes()).toHaveLength(0);
    await confirm(box);
    expect(await screen.findByText(/Absence removed: Mar 1, 2099/)).toBeInTheDocument();
    expect(writes()[0]).toMatchObject({ method: 'DELETE', path: `${ABSENCES}/f1` });
    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
  });

  it.each([
    [
      'a past absence',
      problem(422, 'VALIDATION_FAILED', [{ field: 'absenceId', code: 'PAST_ABSENCE' }]),
      'already past in every warehouse',
    ],
    ['one that is gone', problem(404, 'RESOURCE_NOT_FOUND'), 'nothing to remove'],
  ])('explains %s and offers no second attempt', async (_, reply, text) => {
    write = () => reply;
    open(MANAGER);
    const box = await remove();
    await confirm(box);
    expect(await box.findByRole('alert')).toHaveTextContent(text as string);
    expect(box.getByRole('button', { name: 'Remove absence' })).toBeDisabled();
  });

  it('does not claim a lost removal failed', async () => {
    write = () => 'network';
    open(MANAGER);
    const box = await remove();
    await confirm(box);
    expect(await box.findByRole('alert')).toHaveTextContent('We could not confirm');
    expect(box.getByRole('button', { name: 'Remove absence' })).toBeEnabled();
  });

  it('reports a failure that arrives after the page was left', async () => {
    write = () => 'network';
    const release = hold();
    const { router } = open(MANAGER);
    const box = await remove();
    await confirm(box);
    await act(() => router.navigate('/warehouse'));
    release();
    expect(await screen.findByText(/may not have been removed/)).toBeInTheDocument();
  });
});
