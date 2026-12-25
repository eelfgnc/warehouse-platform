import { Notifications, notifications } from '@mantine/notifications';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { useAuth } from 'react-oidc-context';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { AppRoutes } from '../routes';
import { fakeAuth } from '../test/auth';
import { renderWithProviders } from '../test/render';
import type { Adjustment, StockSummary, Threshold } from './types';

vi.mock('react-oidc-context', () => ({ useAuth: vi.fn(), hasAuthParams: () => false }));

const MUG: StockSummary = {
  productId: '0198c0de-0000-7000-8000-000000000001',
  sku: 'MUG-1',
  name: 'Coffee Mug',
  trackingMode: 'QUANTITY',
  active: false,
  onHand: 0,
  reserved: 0,
  available: 0,
  quarantined: 0,
  lowStock: false,
};
const PEN: StockSummary = {
  ...MUG,
  productId: '0198c0de-0000-7000-8000-000000000002',
  sku: 'PEN-1',
  name: 'Pen',
  active: true,
  onHand: 3,
  available: 3,
  threshold: 5,
  thresholdVersion: 2,
  lowStock: true,
};
const stored = (threshold: number, version: number, product = PEN): Threshold => ({
  productId: product.productId,
  sku: product.sku,
  threshold,
  alertState: product.available < threshold ? 'LOW' : 'OK',
  version,
});

type Reply = { status?: number; body?: unknown } | 'lost';
interface Call {
  method: string;
  path: string;
  search: URLSearchParams;
  body: unknown;
}

const STOCK = '/api/v1/stock-summaries';
const THRESHOLDS = '/api/v1/low-stock-thresholds';
const calls: Call[] = [];
let rows: StockSummary[];
let thresholds: Threshold[];
let corrections: Adjustment[];
/** Overrides the answer of one request. */
let override: (call: Call) => Reply | undefined;

const paged = (content: unknown[], number = 0, size = 20): Reply => ({
  body: {
    content: content.slice(number * size, (number + 1) * size),
    page: {
      number,
      size,
      totalElements: content.length,
      totalPages: Math.ceil(content.length / size),
    },
  },
});
const problem = (status: number, code: string, errors?: unknown[]): Reply => ({
  status,
  body: { status, code, title: code, errors },
});

function answer(call: Call): Reply {
  const number = Number(call.search.get('page') ?? 0);
  const size = Number(call.search.get('size') ?? 20);
  if (call.path === STOCK) return paged(rows, number, size);
  if (call.path === THRESHOLDS) return paged(thresholds, number, size);
  if (call.path.endsWith('/adjustments')) return paged(corrections, number, size);
  if (call.path.startsWith(`${STOCK}/`)) {
    const row = rows.find((r) => call.path.endsWith(r.productId));
    if (!row) return problem(404, 'RESOURCE_NOT_FOUND');
    // what is stored now, which may be newer than the row of the list
    const now = thresholds.find((t) => t.productId === row.productId);
    return {
      body: {
        ...row,
        threshold: now?.threshold,
        thresholdVersion: now?.version,
        lowStock: now?.alertState === 'LOW',
      },
    };
  }
  if (call.method === 'DELETE') return { status: 204 };
  const { threshold } = call.body as { threshold: number };
  return { body: stored(threshold, 1) };
}

const commands = () => calls.filter((c) => c.method !== 'GET');
const reads = (path: string) => calls.filter((c) => c.method === 'GET' && c.path === path);
const detail = (product: StockSummary) => `${STOCK}/${product.productId}`;

function open(path = '/seller/stock') {
  vi.mocked(useAuth).mockReturnValue(fakeAuth({ roles: ['SELLER'] }));
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  renderWithProviders(
    <QueryClientProvider client={client}>
      <Notifications />
      <AppRoutes />
    </QueryClientProvider>,
    [path],
  );
}

beforeEach(() => {
  notifications.clean();
  calls.length = 0;
  rows = [MUG, PEN];
  thresholds = [stored(5, 2)];
  corrections = [];
  override = () => undefined;
  vi.stubGlobal('fetch', async (request: Request) => {
    const url = new URL(request.url);
    const text = await request.text();
    const call = {
      method: request.method,
      path: url.pathname,
      search: url.searchParams,
      body: text ? (JSON.parse(text) as unknown) : undefined,
    };
    calls.push(call);
    const reply = override(call) ?? answer(call);
    if (reply === 'lost') throw new TypeError('Failed to fetch');
    const status = reply.status ?? 200;
    return new Response(status === 204 ? null : JSON.stringify(reply.body), {
      status,
      headers: { 'Content-Type': 'application/json' },
    });
  });
});

async function openDialog(button: string) {
  await userEvent.click(await screen.findByRole('button', { name: button }));
  const dialog = await screen.findByRole('dialog');
  await within(dialog).findByRole('textbox', { name: 'Low-stock threshold' });
  return dialog;
}
const input = () => screen.getByRole('textbox', { name: 'Low-stock threshold' });
async function save(value: string) {
  await userEvent.clear(input());
  if (value) await userEvent.type(input(), value);
  await userEvent.click(screen.getByRole('button', { name: 'Save' }));
}
const closed = () => waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());

describe('low-stock thresholds (UC-INVENTORY-004)', () => {
  it('marks a low product with text and an icon', async () => {
    open();
    const pen = (await screen.findByText('Pen')).closest('tr') as HTMLElement;
    const badge = within(pen).getByText('Low stock').closest('.mantine-Badge-root');
    expect(badge?.querySelector('svg[aria-hidden="true"]')).not.toBeNull();
    expect(screen.getByText(/summed over all warehouses/)).toBeInTheDocument();
  });

  it('sets a first threshold without a version, also for an inactive product without stock', async () => {
    open();
    await openDialog('Set threshold of MUG-1');
    expect(screen.queryByRole('button', { name: 'Remove threshold' })).not.toBeInTheDocument();
    const before = reads(STOCK).length;
    await save('4');
    await closed();
    expect(commands()).toMatchObject([
      { method: 'PUT', path: `${THRESHOLDS}/${MUG.productId}`, body: { threshold: 4 } },
    ]);
    expect(commands()[0]?.body).not.toHaveProperty('version');
    expect(reads(detail(MUG))).toHaveLength(0);
    expect(await screen.findByText(/MUG-1 saved\. The product is low/)).toBeInTheDocument();
    expect(reads(STOCK).length).toBeGreaterThan(before);
  });

  it('allows only whole numbers from 1 to the largest the API takes', async () => {
    open();
    await openDialog('Set threshold of MUG-1');
    for (const value of ['', '0']) {
      await save(value);
      expect(screen.getByText('Enter a whole number, 1 or more')).toBeInTheDocument();
    }
    await save('2147483648');
    expect(screen.getByText('At most 2,147,483,647')).toBeInTheDocument();
    expect(commands()).toHaveLength(0);
  });

  it('reads the threshold and its version with one request and changes it', async () => {
    open();
    await openDialog('Change threshold of PEN-1');
    expect(input()).toHaveValue('5');
    expect(reads(detail(PEN))).toHaveLength(1);
    expect(reads(THRESHOLDS)).toHaveLength(0);
    await save('2');
    await closed();
    expect(commands()[0]?.body).toEqual({ threshold: 2, version: 2 });
    expect(reads(detail(PEN))).toHaveLength(1);
  });

  it('removes a threshold', async () => {
    open();
    await openDialog('Change threshold of PEN-1');
    await userEvent.click(screen.getByRole('button', { name: 'Remove threshold' }));
    await closed();
    expect(commands()).toMatchObject([
      { method: 'DELETE', path: `${THRESHOLDS}/${PEN.productId}` },
    ]);
    expect(await screen.findByText(/PEN-1 removed/)).toBeInTheDocument();
  });

  it('keeps the typed number after a change from elsewhere and saves with the new version', async () => {
    override = (c) =>
      c.method === 'PUT' && (c.body as { version: number }).version === 2
        ? problem(409, 'CONCURRENT_MODIFICATION')
        : undefined;
    open();
    await openDialog('Change threshold of PEN-1');
    thresholds = [stored(8, 3)];
    await save('6');
    expect(await screen.findByText(/It is now 8/)).toBeInTheDocument();
    // one read when opened and one after the conflict
    expect(reads(detail(PEN))).toHaveLength(2);
    expect(input()).toHaveValue('6');
    await userEvent.click(screen.getByRole('button', { name: 'Save' }));
    await closed();
    expect(commands()[1]?.body).toEqual({ threshold: 6, version: 3 });
  });

  it('learns the version when a threshold was set elsewhere in the meantime', async () => {
    override = (c) =>
      c.method === 'PUT' && !(c.body as { version?: number }).version
        ? problem(422, 'VALIDATION_FAILED', [{ field: 'version', code: 'REQUIRED' }])
        : undefined;
    open();
    await openDialog('Set threshold of MUG-1');
    thresholds = [stored(9, 1, MUG)];
    await save('4');
    expect(await screen.findByText(/It is now 9/)).toBeInTheDocument();
    await userEvent.click(screen.getByRole('button', { name: 'Save' }));
    await closed();
    expect(commands()[1]?.body).toEqual({ threshold: 4, version: 1 });
  });

  it('counts a lost answer as saved when the stored number is the typed one', async () => {
    override = (c) => {
      if (c.method !== 'PUT') return undefined;
      thresholds = [stored(7, 3)];
      return 'lost';
    };
    open();
    await openDialog('Change threshold of PEN-1');
    await save('7');
    await closed();
    expect(await screen.findByText(/PEN-1 saved\. The product is low/)).toBeInTheDocument();
  });

  it('says that it could not confirm a lost answer when nothing changed', async () => {
    override = (c) => (c.method === 'PUT' ? 'lost' : undefined);
    open();
    await openDialog('Change threshold of PEN-1');
    await save('7');
    const alert = await screen.findByRole('alert');
    expect(alert).toHaveTextContent('could not confirm');
    expect(alert).toHaveTextContent('currently 5');
    expect(input()).toHaveValue('7');
  });

  it('shows server field errors and other refusals', async () => {
    override = (c) =>
      c.method === 'PUT'
        ? problem(422, 'VALIDATION_FAILED', [{ field: 'threshold', message: 'must be positive' }])
        : c.method === 'DELETE'
          ? problem(403, 'ACCESS_DENIED')
          : undefined;
    open();
    await openDialog('Change threshold of PEN-1');
    await save('7');
    expect(await screen.findByText('must be positive')).toBeInTheDocument();
    await userEvent.click(screen.getByRole('button', { name: 'Remove threshold' }));
    expect(await screen.findByRole('alert')).toHaveTextContent('permission');
  });

  it('treats an already removed threshold as removed', async () => {
    override = (c) => (c.method === 'DELETE' ? problem(404, 'RESOURCE_NOT_FOUND') : undefined);
    open();
    await openDialog('Change threshold of PEN-1');
    thresholds = [];
    await userEvent.click(screen.getByRole('button', { name: 'Remove threshold' }));
    await closed();
  });

  it('says so when a lost removal did not happen', async () => {
    override = (c) => (c.method === 'DELETE' ? 'lost' : undefined);
    open();
    await openDialog('Change threshold of PEN-1');
    await userEvent.click(screen.getByRole('button', { name: 'Remove threshold' }));
    expect(await screen.findByRole('alert')).toHaveTextContent('could not confirm');
  });

  it('says that the threshold is gone when it was removed elsewhere before opening', async () => {
    thresholds = [];
    open();
    await openDialog('Change threshold of PEN-1');
    expect(input()).toHaveValue('');
    expect(screen.getByText(/No threshold is set/)).toBeInTheDocument();
  });

  it('offers a retry when the threshold cannot be read', async () => {
    let fail = true;
    override = (c) =>
      c.path === detail(PEN) && fail ? problem(503, 'SERVICE_UNAVAILABLE') : undefined;
    open();
    await userEvent.click(await screen.findByRole('button', { name: 'Change threshold of PEN-1' }));
    const dialog = await screen.findByRole('dialog');
    expect(await within(dialog).findByRole('alert')).toHaveTextContent('temporarily unavailable');
    fail = false;
    await userEvent.click(within(dialog).getByRole('button', { name: 'Try again' }));
    expect(await within(dialog).findByRole('textbox')).toHaveValue('5');
  });

  it('keeps the low-stock filter, sort and page in the address and goes back a page when the last one empties', async () => {
    rows = Array.from({ length: 11 }, (_, i) => ({ ...PEN, productId: `p-${i}`, sku: `S-${i}` }));
    thresholds = [stored(5, 0, rows[10] as StockSummary)];
    override = (c) => {
      if (c.method === 'DELETE') rows = rows.slice(0, 10);
      return undefined;
    };
    open('/seller/stock?lowStock=true&page=2&size=10&sort=sku,asc');
    await openDialog('Change threshold of S-10');
    const first = reads(STOCK)[0]?.search;
    expect(first?.get('lowStock')).toBe('true');
    expect(first?.get('page')).toBe('1');
    expect(first?.getAll('sort')).toEqual(['sku,asc']);
    await userEvent.click(screen.getByRole('button', { name: 'Remove threshold' }));
    expect(await screen.findByRole('link', { name: 'S-0' })).toBeInTheDocument();
    const last = reads(STOCK).at(-1)?.search;
    expect(last?.get('page')).toBe('0');
    expect(last?.get('lowStock')).toBe('true');
    expect(last?.getAll('sort')).toEqual(['sku,asc']);
  });

  it('says that nothing is low when the filter finds nothing', async () => {
    rows = [];
    open('/seller/stock?lowStock=true');
    expect(await screen.findByText('No products are low on stock')).toBeInTheDocument();
  });
});

describe('correction history (UC-INVENTORY-001)', () => {
  const at = '2026-12-20T10:00:00.000Z';
  const history = `/seller/stock/${PEN.productId}/corrections`;

  it('shows delta, reason and time only, and leads back to the same list', async () => {
    corrections = [
      { adjustmentId: 'a-1', quantityDelta: 1200, reasonCode: 'FOUND', adjustedAt: at },
      {
        adjustmentId: 'a-2',
        quantityDelta: -2,
        reasonCode: 'DAMAGED',
        damageReasonCode: 'MISSING_PARTS',
        adjustedAt: at,
      },
      {
        adjustmentId: 'a-3',
        quantityDelta: -1,
        reasonCode: 'LOST',
        adjustedAt: at,
        // not part of the answer: must not show up even if it were
        ...{ note: 'secret note', warehouseId: 'WH-9', locationCode: 'A-01', actorName: 'Sam' },
      },
    ];
    open('/seller/stock?lowStock=true');
    await userEvent.click(await screen.findByRole('link', { name: 'View corrections of PEN-1' }));
    expect(await screen.findByText('+1,200')).toBeInTheDocument();
    expect(screen.getByText('-2')).toBeInTheDocument();
    expect(screen.getByText('Damaged: Missing parts')).toBeInTheDocument();
    expect(screen.getByText('Lost')).toBeInTheDocument();
    expect(screen.getAllByRole('columnheader').map((h) => h.textContent)).toEqual([
      'Date',
      'Change',
      'Reason',
    ]);
    expect(screen.queryByText(/secret note|WH-9|A-01|Sam/)).not.toBeInTheDocument();
    const query = reads(`${STOCK}/${PEN.productId}/adjustments`)[0]?.search;
    expect([...(query?.keys() ?? [])].sort()).toEqual(['page', 'size']);
    expect(screen.getByRole('link', { name: 'Back to stock' })).toHaveAttribute(
      'href',
      '/seller/stock?lowStock=true',
    );
  });

  it('pages on the server', async () => {
    corrections = Array.from({ length: 25 }, (_, i) => ({
      adjustmentId: `a-${i}`,
      quantityDelta: i + 1,
      reasonCode: 'COUNT_CORRECTION',
      adjustedAt: at,
    }));
    open(`${history}?page=2`);
    expect(await screen.findByText('+21')).toBeInTheDocument();
    expect(screen.queryByText('+1')).not.toBeInTheDocument();
  });

  it('has an empty state and marks an inactive product', async () => {
    open(`/seller/stock/${MUG.productId}/corrections`);
    expect(await screen.findByText('No corrections')).toBeInTheDocument();
    expect(screen.getByText(/Coffee Mug \(inactive product\)/)).toBeInTheDocument();
  });

  it("shows not found for another seller's product", async () => {
    rows = [];
    open(history);
    expect(await screen.findByRole('alert')).toHaveTextContent('could not find');
    expect(screen.getByRole('link', { name: 'Back to stock' })).toBeInTheDocument();
  });

  it('shows an error of the history with a retry', async () => {
    override = (c) =>
      c.path.endsWith('/adjustments') ? problem(503, 'SERVICE_UNAVAILABLE') : undefined;
    open(history);
    expect(await screen.findByRole('alert')).toHaveTextContent('temporarily unavailable');
    override = () => undefined;
    await userEvent.click(screen.getByRole('button', { name: 'Try again' }));
    expect(await screen.findByText('No corrections')).toBeInTheDocument();
  });
});
