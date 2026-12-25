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
import { theme } from '../theme';
import type { AuditEntry } from './api';
import { humanize } from './labels';
import { resourcePath } from './links';

vi.mock('react-oidc-context', () => ({ useAuth: vi.fn(), hasAuthParams: () => false }));
// Mantine scrolls to the chosen option of a select, which jsdom does not implement.
Element.prototype.scrollIntoView ??= () => {};

const PATH = '/warehouse/manager/audit-log';
const API = '/api/v1/ops/audit-entries';
const WH = '0198c0de-0000-7000-8000-000000000401';
const OTHER_WH = '0198c0de-0000-7000-8000-000000000402';
const SELLER = '0198c0de-0000-7000-8000-000000000301';
const ORDER = '0198c0de-0000-7000-8000-000000000201';
const PICKER = 'aaaaaaaa-0000-4000-8000-000000000001';

const PICKED: AuditEntry = {
  id: '0198c0de-0000-7000-8000-000000000001',
  eventId: '0198c0de-0000-7000-8000-000000000011',
  source: '/fulfillment-service',
  actorId: PICKER,
  actorRoles: ['WAREHOUSE_WORKER'],
  sellerId: SELLER,
  warehouseId: WH,
  action: 'ORDER_PICKED',
  resourceType: 'FULFILLMENT_ORDER',
  resourceId: ORDER,
  occurredAt: '2026-12-02T10:00:05.000Z',
  recordedAt: '2026-12-02T10:00:06.000Z',
  traceId: 'trace-1',
  details: {},
};

const UNKNOWN: AuditEntry = {
  ...PICKED,
  id: '0198c0de-0000-7000-8000-000000000002',
  actorId: 'system:inventory-service',
  actorRoles: ['SYSTEM'],
  sellerId: undefined,
  warehouseId: undefined,
  action: 'SOMETHING_BRAND_NEW',
  resourceType: 'PALLET',
  resourceId: 'PAL-7',
  details: {
    note: '<img src=x onerror=alert(1)>',
    changes: { onHand: { old: 3, new: null } },
    warehouseIds: [WH, OTHER_WH],
    forced: false,
  },
};

type Reply = { status?: number; body: unknown };
const problem = (status: number, code: string): Reply => ({
  status,
  body: { status, code, title: code },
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

const calls: URL[] = [];
let listReply: () => Reply;
let detailReply: Reply | undefined;

const warehouse = (id: string, code: string) => ({ id, code, name: `Hall ${code}` });

function answer(url: URL): Reply {
  const path = url.pathname;
  if (path === API) return listReply();
  if (path.startsWith(`${API}/`)) {
    const id = path.slice(API.length + 1);
    return detailReply ?? { body: [PICKED, UNKNOWN].find((e) => e.id === id) };
  }
  if (path === '/api/v1/warehouses') {
    return paged([warehouse(WH, 'WH1'), warehouse(OTHER_WH, 'WH2')]);
  }
  if (path === '/api/v1/staff-members') return paged([{ id: 'm-1' }]);
  if (path === '/api/v1/staff-members/m-1') {
    return { body: { id: 'm-1', keycloakUserId: PICKER, firstName: 'Pia', lastName: 'Picker' } };
  }
  if (path === `/api/v1/sellers/${SELLER}`) return { body: { id: SELLER, companyName: 'Acme' } };
  return problem(404, 'RESOURCE_NOT_FOUND');
}

beforeEach(() => {
  calls.length = 0;
  listReply = () => paged([PICKED, UNKNOWN]);
  detailReply = undefined;
  vi.stubGlobal('fetch', (request: Request) => {
    const url = new URL(request.url);
    calls.push(url);
    const reply = answer(url);
    return Promise.resolve(
      new Response(JSON.stringify(reply.body), {
        status: reply.status ?? 200,
        headers: { 'content-type': 'application/json' },
      }),
    );
  });
});

function open(path = PATH, roles = ['WAREHOUSE_MANAGER']) {
  vi.mocked(useAuth).mockReturnValue(fakeAuth({ roles, claims: { warehouse_ids: [WH] } }));
  const router = createMemoryRouter([{ path: '*', element: <AppRoutes /> }], {
    initialEntries: [path],
  });
  render(
    <MantineProvider theme={theme}>
      <Notifications />
      <QueryClientProvider
        client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}
      >
        <RouterProvider router={router} />
      </QueryClientProvider>
    </MantineProvider>,
  );
  return router;
}

const listCall = () => new URLSearchParams(calls.filter((c) => c.pathname === API).at(-1)?.search);
const rows = async () => {
  const table = await screen.findByRole('region', { name: 'Audit log' });
  return within(table).getAllByRole('row').slice(1) as [HTMLElement, HTMLElement];
};
// By text: an option of a list that has just been shown may not have an accessible name in jsdom yet.
const option = (text: string) => screen.findByText(text, { selector: '[role="option"] span' });
const drawer = () => screen.findByRole('dialog', { name: 'Audit entry' });

describe('audit log: list', () => {
  it('shows who did what, newest first, with a link only where there is a screen', async () => {
    open();
    const [picked, unknown] = await rows();

    expect(within(picked).getByText('Order picked')).toBeInTheDocument();
    expect(await within(picked).findByText('Pia Picker')).toBeInTheDocument();
    expect(within(picked).getByText('Warehouse worker')).toBeInTheDocument();
    expect(await within(picked).findByText('WH1')).toBeInTheDocument();
    expect(within(picked).getByRole('link', { name: '...00000201' })).toHaveAttribute(
      'href',
      `/warehouse/orders/${ORDER}`,
    );
    expect(within(unknown).getByText('Something brand new')).toBeInTheDocument();
    expect(within(unknown).getByText('System (inventory-service)')).toBeInTheDocument();
    expect(within(unknown).getByText('PAL-7')).toBeInTheDocument();
    expect(within(unknown).queryByRole('link')).not.toBeInTheDocument();

    expect(listCall().get('sort')).toBe('occurredAt,desc');
    expect(screen.getByText(/in your time zone/)).toBeInTheDocument();
  });

  it('does not search the staff for users who are not staff', async () => {
    listReply = () => paged([{ ...PICKED, actorRoles: ['SELLER'] }]);
    open();
    const [row] = await rows();

    expect(within(row).getByText('User aaaaaaaa')).toBeInTheDocument();
    expect(within(row).getByText('Seller')).toBeInTheDocument();
    expect(calls.some((c) => c.pathname.startsWith('/api/v1/staff-members'))).toBe(false);
  });

  it('filters by the address and by the inputs, with whole days as instants', async () => {
    const user = userEvent.setup();
    const router = open(
      `${PATH}?resourceType=FULFILLMENT_ORDER&resourceId=${ORDER}&from=2026-12-01&to=2026-12-02`,
    );
    await rows();

    expect(listCall().get('resourceType')).toBe('FULFILLMENT_ORDER');
    expect(listCall().get('resourceId')).toBe(ORDER);
    expect(listCall().get('occurredFrom')).toBe(new Date(2026, 11, 1).toISOString());
    expect(listCall().get('occurredTo')).toBe(new Date(2026, 11, 3).toISOString());

    await user.click(screen.getByRole('combobox', { name: 'Action' }));
    await user.click(await option('Order picked'));
    await waitFor(() => expect(listCall().get('action')).toBe('ORDER_PICKED'));

    await user.type(screen.getByRole('textbox', { name: 'Actor ID' }), `${PICKER}{Enter}`);
    await waitFor(() => expect(listCall().get('actorId')).toBe(PICKER));

    await user.click(screen.getByRole('button', { name: 'Clear filters' }));
    await waitFor(() => expect(router.state.location.search).toBe(''));
    await waitFor(() => expect([...listCall().keys()].sort()).toEqual(['page', 'size', 'sort']));
  });

  it('keeps names and e-mail addresses out of the address and of the request', async () => {
    const user = userEvent.setup();
    const router = open(`${PATH}?actorId=ada@example.test&sellerId=Acme&action=drop%20table`);
    await rows();
    expect([...listCall().keys()].sort()).toEqual(['page', 'size', 'sort']);

    const address = router.state.location.search;
    const actor = screen.getByRole('textbox', { name: 'Actor ID' });
    await user.type(actor, 'ada@example.test{Enter}');
    await user.tab();
    expect(screen.getByText('Enter a user ID or system:service-name')).toBeInTheDocument();
    expect(router.state.location.search).toBe(address);
  });

  it('offers a manager only the own warehouses and an admin all of them', async () => {
    const user = userEvent.setup();
    open();
    await rows();
    await user.click(screen.getByRole('combobox', { name: 'Warehouse' }));
    expect(await option('WH1 - Hall WH1')).toBeInTheDocument();
    expect(screen.queryByText('WH2 - Hall WH2')).not.toBeInTheDocument();
  });

  it('offers an admin every warehouse', async () => {
    const user = userEvent.setup();
    open(PATH, ['ADMIN']);
    await rows();
    await user.click(screen.getByRole('combobox', { name: 'Warehouse' }));
    expect(await option('WH2 - Hall WH2')).toBeInTheDocument();
  });

  it('says when nothing matches the filters', async () => {
    listReply = () => paged([]);
    open(`${PATH}?action=ORDER_PICKED`);
    expect(await screen.findByText('No entries match the filters')).toBeInTheDocument();
  });

  it('shows the error of a failed load', async () => {
    listReply = () => problem(403, 'ACCESS_DENIED');
    open();
    expect(await screen.findByText('You do not have permission to do this.')).toBeInTheDocument();
  });
});

describe('audit log: one entry', () => {
  it('shows details of an unknown action as text, however they are nested', async () => {
    const user = userEvent.setup();
    const router = open();
    const [, row] = await rows();
    await user.click(within(row).getByRole('button', { name: /^Show Something brand new/ }));

    const dialog = await drawer();
    expect(await within(dialog).findByText('<img src=x onerror=alert(1)>')).toBeInTheDocument();
    expect(dialog.querySelector('img')).toBeNull();
    expect(within(dialog).getByText('On hand')).toBeInTheDocument();
    expect(within(dialog).getByText('3')).toBeInTheDocument();
    expect(within(dialog).getByText(OTHER_WH)).toBeInTheDocument();
    expect(within(dialog).getByText('No')).toBeInTheDocument();
    expect(calls.some((c) => c.pathname === `${API}/${UNKNOWN.id}`)).toBe(true);

    await user.click(within(dialog).getByRole('button', { name: 'Close' }));
    await waitFor(() => expect(router.state.location.search).toBe(''));
  });

  it('leads to the history of the resource and to the entries of the actor', async () => {
    const user = userEvent.setup();
    const router = open(`${PATH}?action=ORDER_PICKED&entry=${PICKED.id}`);
    const dialog = await drawer();
    expect(await within(dialog).findByText('No details')).toBeInTheDocument();
    expect(await within(dialog).findByText('Acme')).toBeInTheDocument();

    await user.click(within(dialog).getByRole('button', { name: 'History of this resource' }));
    await waitFor(() =>
      expect(router.state.location.search).toBe(
        `?resourceType=FULFILLMENT_ORDER&resourceId=${ORDER}`,
      ),
    );
    await waitFor(() => expect(listCall().get('resourceId')).toBe(ORDER));
    expect(listCall().has('action')).toBe(false);

    await user.click(within((await rows())[0]).getByRole('button', { name: /^Show Order picked/ }));
    await user.click(
      await within(await drawer()).findByRole('button', { name: 'Entries of this actor' }),
    );
    await waitFor(() => expect(router.state.location.search).toBe(`?actorId=${PICKER}`));
  });

  it('closes a linked entry without leaving the list', async () => {
    const user = userEvent.setup();
    const router = open(`${PATH}?entry=${PICKED.id}`);
    await user.click(within(await drawer()).getByRole('button', { name: 'Close' }));
    await waitFor(() => expect(router.state.location.search).toBe(''));
    expect(router.state.location.pathname).toBe(PATH);
  });

  it('says so when the entry is not there for the caller', async () => {
    detailReply = problem(404, 'RESOURCE_NOT_FOUND');
    open(`${PATH}?entry=${PICKED.id}`);
    const dialog = await drawer();
    expect(
      await within(dialog).findByText(/We could not find what you were looking for/),
    ).toBeInTheDocument();
  });
});

describe('audit log: access', () => {
  it('is in the navigation of managers', async () => {
    open('/warehouse/manager');
    const nav = await screen.findByRole('navigation', { name: 'Main navigation' });
    expect(within(nav).getByRole('link', { name: 'Audit log' })).toHaveAttribute('href', PATH);
  });

  it.each([['WAREHOUSE_WORKER'], ['SELLER']])('is hidden from %s', async (role) => {
    open(PATH, [role]);
    const nav = await screen.findByRole('navigation', { name: 'Main navigation' });
    expect(within(nav).queryByRole('link', { name: 'Audit log' })).not.toBeInTheDocument();
    expect(screen.queryByRole('heading', { name: 'Audit log' })).not.toBeInTheDocument();
    expect(calls.some((c) => c.pathname.startsWith(API))).toBe(false);
  });
});

describe('audit log: words and links', () => {
  it('turns any code or key into words', () => {
    expect(humanize('SELLER_PROFILE_UPDATED')).toBe('Seller profile updated');
    expect(humanize('previousWarehouseIds')).toBe('Previous warehouse ids');
  });

  it('links only to screens the role has, and only for IDs', () => {
    const id = ORDER;
    expect(resourcePath('WAREHOUSE', id, ['WAREHOUSE_MANAGER'])).toBeUndefined();
    expect(resourcePath('WAREHOUSE', id, ['ADMIN'])).toBe(`/admin/warehouses/${id}`);
    expect(resourcePath('STAFF_MEMBER', id, ['WAREHOUSE_MANAGER'])).toBe(
      `/warehouse/manager/staff/${id}`,
    );
    expect(resourcePath('SELLER', id, ['ADMIN'])).toBe(`/admin/sellers/${id}`);
    expect(resourcePath('TASK', id, ['ADMIN'])).toBeUndefined();
    expect(resourcePath('constructor', id, ['ADMIN'])).toBeUndefined();
    expect(resourcePath('PRODUCT', '../admin', ['ADMIN'])).toBeUndefined();
  });
});
