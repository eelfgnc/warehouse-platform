import { MantineProvider } from '@mantine/core';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { useAuth } from 'react-oidc-context';
import { createMemoryRouter, RouterProvider } from 'react-router-dom';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { AppRoutes } from '../routes';
import { fakeAuth } from '../test/auth';
import { theme } from '../theme';

vi.mock('react-oidc-context', () => ({ useAuth: vi.fn(), hasAuthParams: () => false }));

const TASK_ID = '0198c0de-0000-7000-8000-000000000001';
const ORDER_ID = '0198c0de-0000-7000-8000-000000000002';

/** What the API knows; anything else is answered with 404, as for a task of somebody else. */
let replies: Record<string, unknown>;

const paged = (content: unknown[]) => ({
  content,
  page: { number: 0, size: 20, totalElements: content.length, totalPages: 1 },
});

const task = (type: 'PICKING' | 'PACKING') => ({
  id: TASK_ID,
  type,
  status: 'ASSIGNED',
  sourceId: ORDER_ID,
  sourceNumber: 'FO-00000007',
  warehouseId: 'wh-1',
  sellerId: 'seller-1',
  assignee: { staffMemberId: 'me', displayName: 'Jane' },
  createdAt: '2026-12-01T10:00:00.000Z',
  assignmentHistory: [],
});

const order = (status: string) => ({
  id: ORDER_ID,
  orderNumber: 'FO-00000007',
  type: 'STANDARD',
  status,
  sellerId: 'seller-1',
  warehouseId: 'wh-1',
  recipient: { name: 'Ada', address: { line1: '5 Elm Street', city: 'S', country: 'US' } },
  lines: [],
  pickList: [
    {
      allocationId: 'a-1',
      productId: 'p-1',
      sku: 'MUG-1',
      locationId: 'loc-1',
      locationCode: 'A-1',
      quantity: 1,
      units: [],
    },
  ],
  packingAttachmentIds: [],
  createdAt: '2026-12-01T10:00:00.000Z',
  updatedAt: '2026-12-01T10:00:00.000Z',
  version: 1,
});

beforeEach(() => {
  replies = {
    '/api/v1/notifications': paged([
      {
        id: 'n-1',
        type: 'TASK_ASSIGNED',
        title: 'New task',
        body: 'Picking FO-00000007',
        linkResourceType: 'TASK',
        linkResourceId: TASK_ID,
        read: false,
        createdAt: '2026-12-01T10:00:00.000Z',
      },
    ]),
  };
  vi.stubGlobal('fetch', async (request: Request) => {
    const body = replies[new URL(request.url).pathname];
    return new Response(JSON.stringify(body ?? { code: 'RESOURCE_NOT_FOUND' }), {
      status: body ? 200 : 404,
      headers: { 'Content-Type': 'application/json' },
    });
  });
});

function open(path: string) {
  vi.mocked(useAuth).mockReturnValue(fakeAuth({ roles: ['WAREHOUSE_WORKER'] }));
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  const router = createMemoryRouter([{ path: '*', element: <AppRoutes /> }], {
    initialEntries: [path],
  });
  render(
    <MantineProvider theme={theme} env="test">
      <QueryClientProvider client={client}>
        <RouterProvider router={router} />
      </QueryClientProvider>
    </MantineProvider>,
  );
  return router;
}

const follow = async (name: string | RegExp) =>
  userEvent.click(await screen.findByRole('link', { name }));

describe('from a notification to the work of a task', () => {
  it('opens the task and from there the picking screen, which leads back to the order', async () => {
    replies[`/api/v1/tasks/${TASK_ID}`] = task('PICKING');
    replies[`/api/v1/ops/fulfillment-orders/${ORDER_ID}`] = order('READY_FOR_PICKING');
    const router = open('/warehouse/notifications');

    await follow('View task: New task');
    expect(router.state.location.pathname).toBe(`/warehouse/tasks/${TASK_ID}`);
    await follow('Pick order');
    expect(router.state.location.pathname).toBe(`/warehouse/orders/${ORDER_ID}/pick`);
    expect(await screen.findByRole('button', { name: 'Confirm pick' })).toBeEnabled();
    await follow('Back to the order');
    expect(router.state.location.pathname).toBe(`/warehouse/orders/${ORDER_ID}`);
  });

  it('shows the message of the task screen for a task the reader no longer sees', async () => {
    open('/warehouse/notifications');

    await follow('View task: New task');
    expect(await screen.findByRole('button', { name: 'Try again' })).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Back to tasks' })).toBeInTheDocument();
  });
});

describe('an open task whose order is already further', () => {
  it.each([
    ['PICKING', 'PICKED', 'Pick order', 'Nothing to pick', 'This order is already picked.'],
    ['PACKING', 'PACKED', 'Pack order', 'Nothing to pack', 'This order is already packed.'],
  ] as const)('tells so for a %s task', async (type, status, action, title, text) => {
    replies[`/api/v1/tasks/${TASK_ID}`] = task(type);
    replies[`/api/v1/ops/fulfillment-orders/${ORDER_ID}`] = order(status);
    const router = open(`/warehouse/tasks/${TASK_ID}`);

    await follow(action);
    expect(await screen.findByRole('alert', { name: title })).toHaveTextContent(text);
    await follow('Open the order');
    expect(router.state.location.pathname).toBe(`/warehouse/orders/${ORDER_ID}`);
  });
});
