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
import type { Task } from './types';

vi.mock('react-oidc-context', () => ({ useAuth: vi.fn(), hasAuthParams: () => false }));
// Mantine scrolls to the chosen option of a select, which jsdom does not implement.
Element.prototype.scrollIntoView ??= () => {};

const API = '/api/v1/tasks';
const ID = '0198c0de-0000-7000-8000-000000000401';
const WH = '0198c0de-0000-7000-8000-000000000301';
const ME = '0198c0de-0000-7000-8000-000000000501';
const OTHER = '0198c0de-0000-7000-8000-000000000502';
const DETAIL = `${API}/${ID}`;

const TASK: Task = {
  id: ID,
  type: 'RECEIVING',
  status: 'ASSIGNED',
  warehouseId: WH,
  sellerId: 'seller-1',
  sourceType: 'INBOUND_SHIPMENT',
  sourceId: 'shipment-1',
  sourceNumber: 'IN-000101',
  assignee: { staffMemberId: ME, displayName: 'Jane Doe' },
  assignedAt: '2026-12-20T10:00:00Z',
  createdAt: '2026-12-20T09:00:00Z',
  version: 3,
  source: {
    status: 'SUBMITTED',
    attributes: { expectedArrivalDate: '2026-12-28', packageCount: 2 },
    lines: [{ productId: 'p-1', sku: 'MUG-1', quantity: 1200 }],
  },
  assignmentHistory: [
    {
      to: { staffMemberId: ME, displayName: 'Jane Doe' },
      reason: 'TASK_CREATED',
      changedAt: '2026-12-20T10:00:00Z',
    },
  ],
};
const UNASSIGNED: Task = {
  ...TASK,
  status: 'UNASSIGNED',
  assignee: undefined,
  assignedAt: undefined,
  assignmentHistory: [],
};
const STARTED: Task = {
  ...TASK,
  status: 'IN_PROGRESS',
  startedAt: '2026-12-21T08:00:00Z',
  version: 4,
};

const member = (id: string, firstName: string, role = 'WAREHOUSE_WORKER') => ({
  id,
  firstName,
  lastName: 'Doe',
  role,
  status: 'ACTIVE',
  username: firstName.toLowerCase(),
  email: `${firstName.toLowerCase()}@example.com`,
  warehouseIds: [WH],
  keycloakSyncStatus: 'SYNCED',
});

interface Call {
  method: string;
  path: string;
  search: URLSearchParams;
  body: unknown;
  key: string | null;
}
type Reply = { status?: number; body: unknown };
const problem = (status: number, code: string): Reply => ({
  status,
  body: { status, code, title: code },
});
const paged = (content: unknown[], total = content.length, totalPages = 1): Reply => ({
  body: { content, page: { number: 0, size: 20, totalElements: total, totalPages } },
});

const calls: Call[] = [];
let task: Task;
let list: (call: Call) => Reply;
let detail: (() => Reply) | undefined;
let meReply: Reply;
let staffReply: (call: Call) => Reply;
let write: (call: Call) => Reply;

beforeEach(() => {
  calls.length = 0;
  notifications.clean();
  task = TASK;
  list = () => paged([{ ...TASK, source: { lineCount: 1, totalQuantity: 1200 } }]);
  detail = undefined;
  meReply = { body: member(ME, 'Jane', 'WAREHOUSE_MANAGER') };
  staffReply = () => paged([member(ME, 'Jane', 'WAREHOUSE_MANAGER'), member(OTHER, 'Omar')]);
  write = () => {
    task = STARTED;
    return { body: STARTED };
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
  if (call.path === API) return list(call);
  if (call.path === DETAIL) return detail?.() ?? { body: task };
  if (call.path === '/api/v1/staff-members/me') return meReply;
  if (call.path === '/api/v1/staff-members') return staffReply(call);
  if (call.path === '/api/v1/sellers/seller-1') {
    return { body: { id: 'seller-1', companyName: 'Acme Goods' } };
  }
  if (call.path === '/api/v1/warehouses') return paged([{ id: WH, code: 'WH1', name: 'Main' }]);
  return problem(404, 'RESOURCE_NOT_FOUND');
}

const sent = () => calls.filter((c) => c.method !== 'GET');
const to = (path: string) => calls.filter((c) => c.path === path);
/** The requests of the table, not the one that counts the unassigned tasks. */
const lastList = () =>
  to(API)
    .filter((c) => c.search.get('size') !== '1')
    .at(-1)?.search;

function open(path: string, role = 'WAREHOUSE_WORKER') {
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
  /** What the regular refresh does. */
  const refresh = () => act(() => client.refetchQueries());
  return { router, refresh };
}

const openTask = (role?: string) => open(`/warehouse/tasks/${ID}`, role);
const button = (name: string | RegExp) => screen.findByRole('button', { name });
const noButton = (name: string | RegExp) =>
  expect(screen.queryByRole('button', { name })).not.toBeInTheDocument();
const link = (name: string) => screen.findByRole('link', { name });

async function choose(label: string | RegExp, option: string | RegExp) {
  await userEvent.click(await screen.findByRole('combobox', { name: label }));
  await userEvent.click(await screen.findByRole('option', { name: option }));
}

describe('task list (UC-WAREHOUSE-025)', () => {
  it("shows a worker's open tasks, newest first, and opens one", async () => {
    const { router } = open('/warehouse/tasks');

    expect(await screen.findByRole('heading', { name: 'My tasks' })).toBeInTheDocument();
    await link('Receiving IN-000101');
    expect(lastList()?.getAll('status')).toEqual(['UNASSIGNED', 'ASSIGNED', 'IN_PROGRESS']);
    expect(lastList()?.get('sort')).toBe('createdAt,desc');
    expect(screen.getByText('1 line, 1,200 units')).toBeInTheDocument();
    expect(await screen.findByText('Acme Goods')).toBeInTheDocument();
    // nothing of the manager's board
    expect(screen.queryByRole('combobox', { name: 'Assignee' })).not.toBeInTheDocument();
    expect(screen.queryByRole('columnheader', { name: 'Assignee' })).not.toBeInTheDocument();
    expect(to('/api/v1/staff-members')).toHaveLength(0);
    expect(to(API).some((c) => c.search.get('size') === '1')).toBe(false);

    await userEvent.click(await link('Receiving IN-000101'));
    expect(router.state.location.pathname).toBe(`/warehouse/tasks/${ID}`);
  });

  it('filters by status and type, and clears the filters', async () => {
    open('/warehouse/tasks');

    await choose('Show', 'Completed');
    await waitFor(() => expect(lastList()?.getAll('status')).toEqual(['COMPLETED']));
    await choose('Task type', 'Picking');
    await waitFor(() => expect(lastList()?.get('type')).toBe('PICKING'));

    list = () => paged([]);
    await choose('Show', 'All tasks');
    await userEvent.click(await button('Clear filters'));
    expect(await screen.findByText('You have no open tasks')).toBeInTheDocument();
    expect(lastList()?.get('type')).toBeNull();
    expect(to(API).some((c) => !c.search.has('status'))).toBe(true);
  });

  it('shows a failed load with a way to try again', async () => {
    const good = list;
    list = () => problem(500, 'INTERNAL_ERROR');
    open('/warehouse/tasks');

    expect(await screen.findByRole('alert')).toHaveTextContent('Something went wrong on our side');
    list = good;
    await userEvent.click(await button('Try again'));
    expect(await link('Receiving IN-000101')).toBeInTheDocument();
  });

  it('drops a task that was given to someone else at the next refresh', async () => {
    const { refresh } = open('/warehouse/tasks');
    await link('Receiving IN-000101');

    list = () => paged([]);
    await refresh();

    expect(await screen.findByText('You have no open tasks')).toBeInTheDocument();
  });

  it('makes unassigned tasks stand out for a manager', async () => {
    list = (call) =>
      call.search.get('size') === '1'
        ? paged([UNASSIGNED], 2)
        : paged([{ ...UNASSIGNED, source: undefined }]);
    open('/warehouse/tasks', 'WAREHOUSE_MANAGER');

    expect(await screen.findByText('2 tasks are waiting to be assigned.')).toBeInTheDocument();
    expect(await screen.findByText('No worker')).toBeInTheDocument();

    await userEvent.click(await button('Show unassigned'));
    await waitFor(() => expect(lastList()?.getAll('status')).toEqual(['UNASSIGNED']));
    expect(screen.queryByText('2 tasks are waiting to be assigned.')).not.toBeInTheDocument();
  });

  it('lets a manager filter by the person', async () => {
    open('/warehouse/tasks', 'WAREHOUSE_MANAGER');

    await choose('Assignee', 'Omar Doe');

    await waitFor(() => expect(lastList()?.get('assigneeId')).toBe(OTHER));
    expect(to('/api/v1/staff-members')[0]?.search.get('status')).toBe('ACTIVE');
  });
});

describe('task detail (UC-WAREHOUSE-025)', () => {
  it('shows the source, the history and the way to the work screen', async () => {
    openTask();

    expect(await screen.findByRole('heading', { name: 'Receiving IN-000101' })).toBeInTheDocument();
    expect(await screen.findByText('WH1 - Main')).toBeInTheDocument();
    expect(screen.getByText('Submitted')).toBeInTheDocument();
    expect(screen.getByRole('table', { name: 'Lines' })).toHaveTextContent('MUG-11,200');
    const history = screen.getByRole('table', { name: 'Assignment history' });
    expect(history).toHaveTextContent('Jane DoeTask createdSystem');
    expect(await link('Record receipt')).toHaveAttribute(
      'href',
      '/warehouse/inbound-shipments/shipment-1/receive',
    );
    noButton(/assign/i);
  });

  it('answers an unknown or foreign task with the general not-found text', async () => {
    detail = () => problem(404, 'RESOURCE_NOT_FOUND');
    openTask();

    expect(await screen.findByRole('alert')).toHaveTextContent('could not find');
  });

  it('no longer offers a task that was given away while the page was open', async () => {
    const { refresh } = openTask();
    await button('Start task');

    detail = () => problem(404, 'RESOURCE_NOT_FOUND');
    await refresh();

    expect(await screen.findByRole('alert')).toHaveTextContent('given to someone else');
    noButton('Start task');
    expect(screen.queryByRole('link', { name: 'Record receipt' })).not.toBeInTheDocument();
  });

  it.each([
    ['COMPLETED', 'This task is completed', { completedByUserId: '12345678-aaaa' }],
    ['CANCELLED', 'This task was cancelled', { cancelReason: 'NOT_ARRIVED' }],
  ] as const)('shows that an event has closed the task (%s)', async (status, text, fields) => {
    const { refresh } = openTask();
    await button('Start task');

    task = {
      ...TASK,
      ...fields,
      status,
      completedAt: status === 'COMPLETED' ? '2026-12-22T10:00:00Z' : undefined,
      cancelledAt: status === 'CANCELLED' ? '2026-12-22T10:00:00Z' : undefined,
    };
    await refresh();

    expect(await screen.findByText(new RegExp(text))).toBeInTheDocument();
    noButton('Start task');
    expect(await link('View shipment')).toBeInTheDocument();
    expect(
      screen.getByText(status === 'COMPLETED' ? /by User 12345678/ : 'Not arrived'),
    ).toBeInTheDocument();
  });

  it('keeps what it has when a refresh fails', async () => {
    const { refresh } = openTask();
    await button('Start task');

    detail = () => problem(503, 'SERVICE_UNAVAILABLE');
    await refresh();

    expect(await screen.findByText('Could not refresh the task')).toBeInTheDocument();
    expect(await button('Start task')).toBeInTheDocument();
  });
});

describe('start a task (UC-WAREHOUSE-026)', () => {
  it('starts an assigned task once and leads on to the work', async () => {
    openTask();

    await userEvent.dblClick(await button('Start task'));

    expect(await screen.findByText('In progress')).toBeInTheDocument();
    expect(sent()).toHaveLength(1);
    expect(sent()[0]).toMatchObject({ method: 'POST', path: `${DETAIL}/start`, body: {} });
    noButton('Start task');
    expect(await link('Record receipt')).toBeInTheDocument();
  });

  it('treats a second start as done', async () => {
    write = () => {
      task = STARTED;
      return problem(409, 'TASK_ALREADY_STARTED');
    };
    openTask();

    await userEvent.click(await button('Start task'));

    expect(await screen.findByText(/had already been started/)).toBeInTheDocument();
    expect(screen.getByText('In progress')).toBeInTheDocument();
    expect(screen.queryByText('The task was not started')).not.toBeInTheDocument();
  });

  it('shows a task that was closed in the meantime', async () => {
    write = () => {
      task = { ...TASK, status: 'CANCELLED' };
      return problem(409, 'INVALID_STATE_TRANSITION');
    };
    openTask();

    await userEvent.click(await button('Start task'));

    expect(await screen.findByText(/This task was cancelled/)).toBeInTheDocument();
    noButton('Start task');
  });

  it('says why a start was refused', async () => {
    write = () => problem(422, 'TASK_NOT_ASSIGNED_TO_CALLER');
    openTask();

    await userEvent.click(await button('Start task'));

    expect(await screen.findByRole('alert')).toHaveTextContent('This task is not assigned to you.');
  });

  it('offers a manager to start only the own task', async () => {
    task = { ...TASK, assignee: { staffMemberId: OTHER, displayName: 'Omar Doe' } };
    openTask('WAREHOUSE_MANAGER');

    await button('Reassign');
    await waitFor(() => expect(to('/api/v1/staff-members/me')).toHaveLength(1));
    noButton('Start task');
  });

  it('lets a manager start a task assigned to themself', async () => {
    openTask('WAREHOUSE_MANAGER');

    expect(await button('Start task')).toBeInTheDocument();
  });

  it('says when it cannot tell whether the task is the manager’s', async () => {
    meReply = problem(500, 'INTERNAL_ERROR');
    openTask('WAREHOUSE_MANAGER');

    expect(
      await screen.findByText('We could not check whether this task is yours'),
    ).toBeInTheDocument();
    noButton('Start task');
    meReply = { body: member(ME, 'Jane') };
    await userEvent.click(await button('Check again'));
    expect(await button('Start task')).toBeInTheDocument();
  });

  it('gives an admin neither start nor work screen', async () => {
    openTask('ADMIN');

    expect(await link('View shipment')).toBeInTheDocument();
    noButton('Start task');
    expect(to('/api/v1/staff-members/me')).toHaveLength(0);
  });
});

describe('assign a task (UC-WAREHOUSE-027)', () => {
  const assigned: Task = {
    ...TASK,
    assignee: { staffMemberId: OTHER, displayName: 'Omar Doe' },
    version: 4,
  };

  async function openDialog(start: Task = UNASSIGNED) {
    task = start;
    const view = openTask('WAREHOUSE_MANAGER');
    await userEvent.click(await button(start.assignee ? 'Reassign' : 'Assign'));
    return { ...view, dialog: await screen.findByRole('dialog') };
  }
  const confirm = () => userEvent.click(screen.getByRole('button', { name: 'Confirm' }));

  it('offers the active staff of the warehouse, over all pages, and assigns', async () => {
    staffReply = (call) =>
      call.search.get('page') === '0'
        ? paged([member(ME, 'Jane', 'WAREHOUSE_MANAGER')], 2, 2)
        : paged([member(OTHER, 'Omar')], 2, 2);
    write = () => {
      task = assigned;
      return { body: assigned };
    };
    await openDialog();

    await confirm();
    expect(await screen.findByText('Select a person')).toBeInTheDocument();
    expect(sent()).toHaveLength(0);

    await choose(/Assign to/, 'Omar Doe (Warehouse worker)');
    await confirm();

    expect(await screen.findByText('The task is assigned to Omar Doe.')).toBeInTheDocument();
    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
    const asked = to('/api/v1/staff-members')[0]?.search;
    expect([asked?.get('status'), asked?.get('warehouseId')]).toEqual(['ACTIVE', WH]);
    expect(sent()[0]).toMatchObject({
      path: `${DETAIL}/assign`,
      body: { assigneeStaffMemberId: OTHER, version: 3 },
    });
    expect(sent()[0]?.key).toBeTruthy();
    expect(await button('Reassign')).toBeInTheDocument();
  });

  it.each([
    [422, 'ASSIGNEE_INACTIVE', 'The selected person is not active.'],
    [422, 'ASSIGNEE_NOT_IN_WAREHOUSE', 'The selected person does not work in this warehouse.'],
    [422, 'WAREHOUSE_INACTIVE', 'This warehouse is deactivated'],
    [409, 'INVALID_STATE_TRANSITION', 'This task is completed or cancelled'],
    [409, 'CONCURRENT_MODIFICATION', 'This task changed in the meantime'],
  ])('explains %s %s', async (status, code, message) => {
    write = () => problem(status, code);
    const { dialog } = await openDialog(TASK);

    await choose(/Assign to/, 'Omar Doe (Warehouse worker)');
    await confirm();

    expect(await within(dialog).findByRole('alert')).toHaveTextContent(message);
    expect(within(dialog).getByRole('alert')).toHaveTextContent('The task was not assigned');
  });

  it('does not send an outdated version', async () => {
    const { refresh, dialog } = await openDialog(TASK);
    await choose(/Assign to/, 'Omar Doe (Warehouse worker)');

    task = STARTED;
    await refresh();

    expect(await within(dialog).findByText(/changed in the meantime/)).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Confirm' })).toBeDisabled();
  });

  it('repeats a lost command with the same key', async () => {
    write = () => {
      throw new TypeError('lost');
    };
    const { dialog } = await openDialog(TASK);
    await choose(/Assign to/, 'Omar Doe (Warehouse worker)');

    await confirm();
    expect(await within(dialog).findByRole('alert')).toHaveTextContent('could not confirm');
    await confirm();

    await waitFor(() => expect(sent()).toHaveLength(2));
    expect(sent()[1]?.key).toBe(sent()[0]?.key);
  });

  it('shows loading problems and an empty warehouse', async () => {
    staffReply = () => problem(503, 'SERVICE_UNAVAILABLE');
    const { dialog } = await openDialog();

    expect(await within(dialog).findByRole('alert')).toHaveTextContent('could not be loaded');
    staffReply = () => paged([]);
    await userEvent.click(await button('Load staff again'));
    expect(await within(dialog).findByText(/no active staff member/)).toBeInTheDocument();
  });

  it('is not offered to a worker or for a closed task', async () => {
    task = { ...TASK, status: 'COMPLETED' };
    openTask('WAREHOUSE_MANAGER');

    expect(await screen.findByText(/This task is completed/)).toBeInTheDocument();
    noButton(/assign/i);
  });
});
