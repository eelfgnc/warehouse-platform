import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { useAuth } from 'react-oidc-context';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { AppRoutes } from '../routes';
import { fakeAuth } from '../test/auth';
import { renderWithProviders } from '../test/render';
import type { HistoryEntry } from './api';
import { HistoryPanel } from './HistoryPanel';
import { actionLabel, actorLabel } from './labels';

vi.mock('react-oidc-context', () => ({ useAuth: vi.fn(), hasAuthParams: () => false }));

const ID = '0198c0de-0000-7000-8000-000000000001';
const HISTORY = '/api/v1/audit-entries';

const entry = (n: number, action: string, actorRoles: string[]): HistoryEntry => ({
  id: `e-${n}`,
  action,
  actorRoles,
  resourceType: 'FULFILLMENT_ORDER',
  resourceId: ID,
  occurredAt: `2026-12-${String(n).padStart(2, '0')}T10:00:00.000Z`,
});

type Reply = { status?: number; body?: unknown };
const calls: { url: URL; headers: Headers }[] = [];
let respond: (url: URL) => Reply;

const page = (content: HistoryEntry[], total = content.length, number = 0): Reply => ({
  body: {
    content,
    page: { number, size: 10, totalElements: total, totalPages: Math.ceil(total / 10) },
  },
});
const failure: Reply = {
  status: 400,
  body: { status: 400, code: 'VALIDATION_FAILED', title: 'x', correlationId: 'c-1' },
};
const historyCalls = () => calls.filter((c) => c.url.pathname === HISTORY);

beforeEach(() => {
  calls.length = 0;
  respond = () => page([entry(2, 'ORDER_SHIPPED', ['WAREHOUSE_WORKER'])]);
  vi.mocked(useAuth).mockReturnValue(fakeAuth({ roles: ['SELLER'] }));
  vi.stubGlobal('fetch', (request: Request) => {
    const url = new URL(request.url);
    calls.push({ url, headers: request.headers });
    const reply = respond(url);
    return Promise.resolve(
      new Response(JSON.stringify(reply.body), {
        status: reply.status ?? 200,
        headers: { 'Content-Type': 'application/json' },
      }),
    );
  });
});

function render(ui: React.ReactElement, path = '/') {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  renderWithProviders(<QueryClientProvider client={client}>{ui}</QueryClientProvider>, [path]);
}

const show = () => userEvent.click(screen.getByRole('button', { name: 'Show history' }));

async function openPanel() {
  render(<HistoryPanel resourceType="FULFILLMENT_ORDER" resourceId={ID} />);
  await show();
}

/** The cell texts of the body rows, without the date. */
async function rows() {
  const table = await screen.findByRole('table');
  return within(table)
    .getAllByRole('row')
    .slice(1)
    .map((row) =>
      within(row)
        .getAllByRole('cell')
        .slice(1)
        .map((cell) => cell.textContent),
    );
}

describe('history panel (UC-ACTIVITY-002)', () => {
  it('reads nothing until it is opened, then asks for the record, newest first', async () => {
    render(<HistoryPanel resourceType="FULFILLMENT_ORDER" resourceId={ID} />);
    expect(calls).toHaveLength(0);

    await show();

    expect(await rows()).toEqual([['Order shipped', 'Warehouse staff']]);
    const call = historyCalls().at(0);
    expect(Object.fromEntries(call?.url.searchParams ?? [])).toEqual({
      resourceType: 'FULFILLMENT_ORDER',
      resourceId: ID,
      page: '0',
      size: '10',
      sort: 'occurredAt,desc',
    });
    expect(call?.headers.get('Authorization')).toMatch(/^Bearer /);

    await userEvent.click(screen.getByRole('button', { name: 'Hide history' }));
    expect(screen.queryByRole('table')).not.toBeInTheDocument();
  });

  it('words every entry for a seller, also unknown actions and unusual roles', async () => {
    respond = () =>
      page([
        entry(5, 'SOMETHING_NEW', []),
        entry(4, 'PRODUCT_CREATED', ['SELLER']),
        entry(3, 'ORDER_PACKED', ['WAREHOUSE_WORKER', 'WAREHOUSE_MANAGER', 'offline_access']),
        entry(2, 'FULFILLMENT_ORDER_PUT_ON_HOLD', ['SYSTEM']),
        entry(1, 'PRODUCT_DEACTIVATED', ['ADMIN']),
      ]);

    await openPanel();

    expect(await rows()).toEqual([
      ['Other activity', 'Not recorded'],
      ['Product created', 'You'],
      ['Order packed', 'Warehouse staff, Warehouse manager'],
      ['Order put on hold', 'Automatic'],
      ['Product deactivated', 'Administrator'],
    ]);
  });

  it('pages through a long history', async () => {
    respond = (url) =>
      url.searchParams.get('page') === '1'
        ? page([entry(1, 'FULFILLMENT_ORDER_CREATED', ['SELLER'])], 11, 1)
        : page([entry(2, 'ORDER_PICKED', ['WAREHOUSE_WORKER'])], 11);
    await openPanel();
    await screen.findByText('Order picked');

    await userEvent.click(screen.getByRole('button', { name: '2' }));

    expect(await screen.findByText('Order created')).toBeInTheDocument();
    expect(historyCalls().at(-1)?.url.searchParams.get('page')).toBe('1');
  });

  it('says that there is no history yet and reads it again on request', async () => {
    respond = () => page([]);
    await openPanel();
    expect(await screen.findByText('No history yet')).toBeInTheDocument();
    expect(screen.getByText('New activity can take a few seconds to appear.')).toBeInTheDocument();

    respond = () => page([entry(1, 'FULFILLMENT_ORDER_CREATED', ['SELLER'])]);
    await userEvent.click(screen.getByRole('button', { name: 'Refresh history' }));

    expect(await screen.findByText('Order created')).toBeInTheDocument();
  });

  it('shows the error with its reference and tries again', async () => {
    respond = () => failure;
    await openPanel();
    expect(await screen.findByRole('alert')).toHaveTextContent('(Reference: c-1)');
    expect(screen.queryByRole('button', { name: 'Refresh history' })).not.toBeInTheDocument();

    respond = () => page([entry(1, 'FULFILLMENT_ORDER_CREATED', ['SELLER'])]);
    await userEvent.click(screen.getByRole('button', { name: 'Try again' }));

    expect(await screen.findByText('Order created')).toBeInTheDocument();
  });

  it('keeps the loaded entries when a refresh fails', async () => {
    await openPanel();
    await screen.findByText('Order shipped');

    respond = () => failure;
    await userEvent.click(screen.getByRole('button', { name: 'Refresh history' }));

    expect(await screen.findByRole('alert')).toHaveTextContent('Could not refresh the list');
    expect(screen.getByText('Order shipped')).toBeInTheDocument();
  });
});

describe('wording', () => {
  // The initial allowlist of activity.audit.seller-visible-actions.
  it.each(
    `SELLER_PROFILE_UPDATED PRODUCT_CREATED PRODUCT_UPDATED PRODUCT_DEACTIVATED PRODUCT_REACTIVATED
     TRACKING_MODE_RESTORED INBOUND_SHIPMENT_SUBMITTED INBOUND_SHIPMENT_CANCELLED
     INBOUND_RECEIPT_RECORDED INSPECTION_COMPLETED PUT_AWAY_RECORDED STOCK_ADJUSTED
     QUARANTINE_LOT_CREATED QUARANTINE_DECISION_MADE QUARANTINE_DISPOSED QUARANTINE_RETURNED
     LOW_STOCK_THRESHOLD_CHANGED FULFILLMENT_ORDER_CREATED FULFILLMENT_ORDER_CANCELLED
     FULFILLMENT_ORDER_PUT_ON_HOLD RESERVATION_RETRIED ORDER_PICKED ORDER_PACKED ORDER_SHIPPED
     ORDER_TRACKING_CORRECTED RETURN_TO_SELLER_ORDER_CREATED ATTACHMENT_UPLOADED
     ATTACHMENT_DELETED`.split(/\s+/),
  )('has its own text for %s', (action) => {
    expect(actionLabel(action)).not.toBe('Other activity');
  });

  it('names a role once', () => {
    expect(actorLabel(['SELLER', 'SELLER'])).toBe('You');
  });
});

describe('history panel on the pages', () => {
  const at = '2026-12-01T10:00:00.000Z';
  const address = { line1: '1 Dock Road', city: 'Ankara', country: 'TR' };
  const product = {
    id: ID,
    sellerId: 's-1',
    sku: 'MUG-1',
    name: 'Coffee Mug',
    weightGrams: 1,
    lengthMm: 1,
    widthMm: 1,
    heightMm: 1,
    trackingMode: 'QUANTITY',
    trackingModeLocked: false,
    active: true,
    createdAt: at,
    updatedAt: at,
    version: 0,
  };
  const shipment = {
    id: ID,
    shipmentNumber: 'IN-000101',
    status: 'DRAFT',
    shipTo: address,
    lines: [],
    packages: [],
    createdAt: at,
    version: 0,
  };
  const order = {
    id: ID,
    orderNumber: 'FO-00000201',
    type: 'STANDARD',
    status: 'SHIPPED',
    recipient: { name: 'Ada Buyer', address },
    lines: [],
    packingAttachmentIds: [],
    createdAt: at,
    updatedAt: at,
    version: 0,
  };
  const open = (path: string, record: object) => {
    respond = (url) => (url.pathname === HISTORY ? page([]) : { body: record });
    render(<AppRoutes />, path);
  };
  const filter = () => {
    const params = historyCalls().at(0)?.url.searchParams;
    return [params?.get('resourceType'), params?.get('resourceId')];
  };

  it.each([
    // no type: the low-stock threshold of a product is another type with the product ID
    [`/seller/products/${ID}`, product, null],
    [`/seller/inbound-shipments/${ID}`, shipment, 'INBOUND_SHIPMENT'],
    [`/seller/orders/${ID}`, order, 'FULFILLMENT_ORDER'],
  ])('%s', async (path, record, type) => {
    open(path, record);
    await screen.findByRole('button', { name: 'Show history' });
    await show();

    await screen.findByText('No history yet');
    expect(filter()).toEqual([type, ID]);
  });

  it('is not on the product page of staff', async () => {
    vi.mocked(useAuth).mockReturnValue(fakeAuth({ roles: ['ADMIN'] }));
    open(`/warehouse/products/${ID}`, product);

    expect(await screen.findByRole('heading', { name: 'Coffee Mug' })).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Show history' })).not.toBeInTheDocument();
  });
});
