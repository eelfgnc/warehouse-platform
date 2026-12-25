import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { act, fireEvent, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { useAuth } from 'react-oidc-context';
import { useLocation } from 'react-router-dom';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { AppRoutes } from '../routes';
import { fakeAuth } from '../test/auth';
import { renderWithProviders } from '../test/render';
import type { Notification } from './api';
import { notificationLink } from './links';

vi.mock('react-oidc-context', () => ({ useAuth: vi.fn(), hasAuthParams: () => false }));
// every other test file runs without the bell (bell.testSetup.ts)
vi.unmock('./NotificationBell');

const ID = '0198c0de-0000-7000-8000-00000000000';
function notification(n: number, extra: Partial<Notification> = {}): Notification {
  return {
    id: `${ID}${n}`,
    type: 'LOW_STOCK',
    title: `Title ${n}`,
    body: `Body ${n}`,
    occurredAt: '2026-12-01T10:00:00Z',
    createdAt: '2026-12-01T10:00:00Z',
    read: false,
    ...extra,
  };
}

let stored: Notification[];
let requests: string[];
let failures: Record<string, { status: number; code: string } | undefined>;

beforeEach(() => {
  stored = [notification(1), notification(2), notification(3, { read: true })];
  requests = [];
  failures = {};
  vi.stubGlobal('fetch', async (request: Request) => {
    const url = new URL(request.url);
    const path = url.pathname.replace('/api/v1/', '');
    requests.push(`${request.method} ${path}${url.search}`);
    expect(request.headers.get('Authorization')).toMatch(/^Bearer /);
    const json = (body: unknown, status = 200) =>
      new Response(JSON.stringify(body), {
        status,
        headers: { 'Content-Type': 'application/json' },
      });
    const failure = failures[path.replace(/notifications\/[0-9a-f-]{36}\//, 'notifications/x/')];
    if (failure) return json({ ...failure, title: failure.code }, failure.status);

    const unreadCount = () => stored.filter((n) => !n.read).length;
    if (path === 'notifications/unread-count') return json({ unreadCount: unreadCount() });
    if (path === 'notifications/mark-all-read') {
      stored = stored.map((n) => ({ ...n, read: true }));
      return json({ unreadCount: 0 });
    }
    const one = /^notifications\/(.+)\/mark-read$/.exec(path)?.[1];
    if (one) {
      stored = stored.map((n) => (n.id === one ? { ...n, read: true } : n));
      return json(stored.find((n) => n.id === one));
    }
    if (path === 'notifications') {
      const read = url.searchParams.get('read');
      const rows = stored.filter((n) => read === null || String(n.read) === read);
      const size = Number(url.searchParams.get('size'));
      const page = Number(url.searchParams.get('page'));
      return json({
        content: rows.slice(page * size, (page + 1) * size),
        page: {
          size,
          number: page,
          totalElements: rows.length,
          totalPages: Math.ceil(rows.length / size),
        },
      });
    }
    return json({ status: 404, code: 'RESOURCE_NOT_FOUND', title: 'Not found' }, 404);
  });
});

afterEach(() => {
  vi.useRealTimers();
});

function Location() {
  const { pathname, search } = useLocation();
  return <output aria-label="location">{pathname + search}</output>;
}

function open(path = '/notifications', roles: string[] = ['SELLER']) {
  vi.mocked(useAuth).mockReturnValue(fakeAuth({ roles }));
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  renderWithProviders(
    <QueryClientProvider client={client}>
      <AppRoutes />
      <Location />
    </QueryClientProvider>,
    [path],
  );
}

const bell = () => screen.getByRole('link', { name: /^Notifications/ });
const findBell = () => screen.findByRole('link', { name: /^Notifications/ });
const location = () => screen.getByRole('status', { name: 'location' }).textContent;
const markOne = (n: number) => screen.findByRole('button', { name: `Mark as read: Title ${n}` });
const markAll = () => screen.getByRole('button', { name: 'Mark all as read' });

describe('notification bell', () => {
  it.each([
    [['SELLER']],
    [['WAREHOUSE_WORKER']],
    [['WAREHOUSE_MANAGER']],
    [['ADMIN']],
    [[] as string[]],
  ])('shows the unread count to a user with roles %j', async (roles) => {
    open('/nowhere', roles);
    expect(
      await screen.findByRole('link', { name: 'Notifications, 2 unread' }),
    ).toBeInTheDocument();
    expect(screen.getByText('2')).toBeInTheDocument();
  });

  it('asks again every 60 seconds', async () => {
    vi.useFakeTimers();
    open('/nowhere');
    const count = () => requests.filter((r) => r.includes('unread-count')).length;
    await act(() => vi.advanceTimersByTimeAsync(100));
    expect(count()).toBe(1);
    stored.push(notification(4));
    await act(() => vi.advanceTimersByTimeAsync(58_000));
    expect(count()).toBe(1);
    await act(() => vi.advanceTimersByTimeAsync(2_000));
    expect(count()).toBe(2);
    expect(bell()).toHaveAccessibleName('Notifications, 3 unread');
  });

  it('does not poll twice while the list is open', async () => {
    vi.useFakeTimers();
    open('/notifications');
    const count = () => requests.filter((r) => r.includes('unread-count')).length;
    await act(() => vi.advanceTimersByTimeAsync(100));
    const first = count();
    await act(() => vi.advanceTimersByTimeAsync(60_000));
    expect(count()).toBe(first + 1);
  });

  it('caps the badge at 99+', async () => {
    stored = Array.from({ length: 120 }, (_, i) => notification(i));
    open('/nowhere');
    expect(await screen.findByText('99+')).toBeInTheDocument();
    expect(bell()).toHaveAccessibleName('Notifications, 120 unread');
  });

  it('shows no badge without unread notifications or when the count fails', async () => {
    failures['notifications/unread-count'] = { status: 500, code: 'INTERNAL_ERROR' };
    open('/nowhere');
    await waitFor(() => expect(requests).toContain('GET notifications/unread-count'));
    expect(bell()).toHaveAccessibleName('Notifications');
    expect(screen.queryByRole('alert')).not.toBeInTheDocument();
  });

  it('opens the list and loads it again on a second click', async () => {
    open('/seller');
    await userEvent.click(await findBell());
    expect(await screen.findByText('Body 1')).toBeInTheDocument();
    expect(location()).toBe('/notifications');
    stored.unshift(notification(4));
    await userEvent.click(bell());
    expect(await screen.findByText('Body 4')).toBeInTheDocument();
  });

  it('keeps warehouse staff in the touch-friendly warehouse screens', async () => {
    open('/warehouse', ['WAREHOUSE_WORKER']);
    await findBell();
    expect(bell().style.getPropertyValue('--ai-size')).toContain('2.75rem');
    await userEvent.click(bell());
    expect(location()).toBe('/warehouse/notifications');
    expect(await markOne(1)).toHaveAttribute('data-size', 'lg');
    expect(markAll()).toHaveAttribute('data-size', 'lg');
  });

  it('does not send a role-less user to the warehouse page', () => {
    open('/warehouse', []);
    expect(bell()).toHaveAttribute('href', '/notifications');
  });
});

describe('notification list (UC-ACTIVITY-007)', () => {
  it('asks for the first page without a sort and lists read and unread ones', async () => {
    open();
    expect(await screen.findByText('Body 3')).toBeInTheDocument();
    expect(requests).toContain('GET notifications?page=0&size=20');
    expect(screen.getAllByRole('button', { name: /^Mark as read:/ })).toHaveLength(2);
    expect(within(screen.getByRole('table')).getAllByText('Unread')).toHaveLength(2);
  });

  it('marks one as read and lowers the unread count', async () => {
    open();
    await userEvent.click(await markOne(1));
    await waitFor(() => expect(bell()).toHaveAccessibleName('Notifications, 1 unread'));
    expect(requests).toContain(`POST notifications/${ID}1/mark-read`);
    await waitFor(() =>
      expect(screen.queryByRole('button', { name: 'Mark as read: Title 1' })).toBeNull(),
    );
  });

  it('marks all as read and disables the button', async () => {
    open();
    await screen.findByText('Body 1');
    await userEvent.click(markAll());
    await waitFor(() => expect(bell()).toHaveAccessibleName('Notifications'));
    await waitFor(() =>
      expect(within(screen.getByRole('table')).queryByText('Unread')).not.toBeInTheDocument(),
    );
    expect(markAll()).toBeDisabled();
  });

  it('filters unread ones and has its own empty state', async () => {
    stored = [notification(3, { read: true })];
    open();
    await screen.findByText('Body 3');
    await userEvent.click(screen.getByRole('combobox', { name: 'Show' }));
    // jsdom has no layout, so the dropdown may count as detached from its input and stay hidden
    const options = await screen.findAllByRole('option', { hidden: true });
    fireEvent.click(options.find((o) => o.textContent === 'Unread') as HTMLElement);
    expect(await screen.findByText('No unread notifications')).toBeInTheDocument();
    expect(requests).toContain('GET notifications?page=0&size=20&read=false');
    await userEvent.click(screen.getByRole('button', { name: 'Show all' }));
    expect(await screen.findByText('Body 3')).toBeInTheDocument();
  });

  it('asks for read ones', async () => {
    stored = [];
    open('/notifications?read=true');
    expect(await screen.findByText('No read notifications')).toBeInTheDocument();
    expect(requests).toContain('GET notifications?page=0&size=20&read=true');
  });

  it('goes back a page when marking as read empties the last one', async () => {
    stored = Array.from({ length: 11 }, (_, i) => notification(i));
    open('/notifications?read=false&size=10&page=2');
    await userEvent.click(await markOne(10));
    expect(await screen.findByText('Body 0')).toBeInTheDocument();
    expect(location()).toBe('/notifications?read=false&size=10');
  });

  it('shows the empty state', async () => {
    stored = [];
    open();
    expect(await screen.findByText('No notifications yet')).toBeInTheDocument();
  });

  it('shows an error with retry', async () => {
    failures['notifications'] = { status: 503, code: 'SERVICE_UNAVAILABLE' };
    open();
    expect(await screen.findByRole('alert')).toHaveTextContent('temporarily unavailable');
    failures = {};
    await userEvent.click(screen.getByRole('button', { name: 'Try again' }));
    expect(await screen.findByText('Body 1')).toBeInTheDocument();
  });

  it('explains a notification that is gone and reloads the list', async () => {
    failures['notifications/x/mark-read'] = { status: 404, code: 'RESOURCE_NOT_FOUND' };
    open();
    const button = await markOne(1);
    stored = stored.slice(1);
    await userEvent.click(button);
    expect(await screen.findByRole('alert')).toHaveTextContent('could not find');
    await waitFor(() => expect(screen.queryByText('Body 1')).not.toBeInTheDocument());
  });

  it('shows why marking all as read failed', async () => {
    failures['notifications/mark-all-read'] = { status: 401, code: 'UNAUTHENTICATED' };
    open();
    await screen.findByText('Body 1');
    await userEvent.click(markAll());
    expect(await screen.findByRole('alert')).toHaveTextContent('session has expired');
    expect(bell()).toHaveAccessibleName('Notifications, 2 unread');
  });

  it('shows an unknown type with its text and without a link', async () => {
    stored = [
      notification(1, {
        type: 'SOMETHING_NEW',
        linkResourceType: 'SOMETHING',
        linkResourceId: `${ID}9`,
      }),
    ];
    open();
    expect(await screen.findByText('Body 1')).toBeInTheDocument();
    expect(screen.queryByRole('link', { name: /^View/ })).not.toBeInTheDocument();
    expect(screen.queryByText('SOMETHING_NEW')).not.toBeInTheDocument();
  });

  it('links to the screen of the resource', async () => {
    stored = [notification(1, { linkResourceType: 'PRODUCT', linkResourceId: `${ID}9` })];
    open();
    const link = await screen.findByRole('link', { name: 'View product: Title 1' });
    expect(link).toHaveAttribute('href', `/seller/products/${ID}9`);
  });
});

describe('notification links', () => {
  const to = (
    linkResourceType: string | undefined,
    ...roles: Parameters<typeof notificationLink>[1]
  ) => notificationLink(notification(1, { linkResourceType, linkResourceId: 'r' }), roles)?.to;

  it('leads each user to a screen they have', () => {
    expect(to('INBOUND_SHIPMENT', 'SELLER')).toBe('/seller/inbound-shipments/r');
    expect(to('PRODUCT', 'SELLER')).toBe('/seller/products/r');
    expect(to('FULFILLMENT_ORDER', 'SELLER')).toBe('/seller/orders/r');
    expect(to('SELLER_APPLICATION', 'ADMIN')).toBe('/admin/seller-applications/r');
    expect(to('SELLER_APPLICATION')).toBe('/apply');
  });

  it('leads staff, and nobody else, to a task', () => {
    for (const role of ['WAREHOUSE_WORKER', 'WAREHOUSE_MANAGER', 'ADMIN'] as const) {
      expect(to('TASK', role)).toBe('/warehouse/tasks/r');
    }
    expect(to('TASK', 'SELLER')).toBeUndefined();
    expect(to('TASK')).toBeUndefined();
  });

  it('has no link without a screen or without access to it', () => {
    expect(to('SELLER_APPLICATION', 'SELLER')).toBeUndefined();
    expect(to('INBOUND_SHIPMENT', 'WAREHOUSE_WORKER')).toBeUndefined();
    expect(to('PRODUCT', 'ADMIN')).toBeUndefined();
    expect(to('FULFILLMENT_ORDER')).toBeUndefined();
    expect(to('QUARANTINE_LOT', 'SELLER')).toBeUndefined();
    expect(to(undefined, 'SELLER')).toBeUndefined();
  });
});
