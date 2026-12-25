import { Notifications } from '@mantine/notifications';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { useAuth } from 'react-oidc-context';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { AppRoutes } from '../routes';
import { fakeAuth } from '../test/auth';
import { renderWithProviders } from '../test/render';
import type { LotDetail } from './types';

vi.mock('react-oidc-context', () => ({ useAuth: vi.fn(), hasAuthParams: () => false }));
// Mantine scrolls to the chosen option of a select, which jsdom does not implement.
Element.prototype.scrollIntoView ??= () => {};

const API = '/api/v1/ops/quarantine-lots';
const PAGE = '/warehouse/quarantine';
const id = (suffix: string) => `0198c0de-0000-7000-8000-0000000000${suffix}`;
const LOT: LotDetail = {
  lotId: id('01'),
  lotNumber: 'QL-000001',
  productId: id('02'),
  sku: 'SKU-1',
  trackingMode: 'SERIALIZED',
  quantity: 2,
  status: 'DISPOSAL_REQUESTED',
  sourceType: 'INSPECTION',
  sourceShipmentNumber: 'IS-000007',
  sourceShipmentId: id('03'),
  createdAt: '2026-12-01T10:00:00.000Z',
  version: 2,
  sellerId: id('04'),
  warehouseId: id('05'),
  locationId: id('06'),
  locationCode: 'Q-01',
  reasons: [{ reasonCode: 'DEFECTIVE', quantity: 2, note: 'Does not switch on' }],
  attachmentIds: [id('07'), id('08')],
  units: [
    {
      unitId: id('09'),
      barcode: 'U-0001',
      manufacturerSerial: 'MS-9',
      reasonCode: 'DEFECTIVE',
      status: 'QUARANTINED',
    },
  ],
  decision: 'DISPOSE',
  decidedAt: '2026-12-05T10:00:00.000Z',
};
const DISPOSED: LotDetail = {
  ...LOT,
  status: 'DISPOSED',
  version: 3,
  disposedAt: '2026-12-10T10:00:00.000Z',
  disposedByUserId: 'abcdef12-0000-7000-8000-000000000000',
  disposalNote: 'Sent to recycling',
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
const paged = (content: unknown[]): Reply => ({
  body: {
    content,
    page: { number: 0, size: 100, totalElements: content.length, totalPages: 1 },
  },
});

const calls: Call[] = [];
let lot: LotDetail;
let lots: LotDetail[];
/** Overrides the answer of the disposal; may throw to lose the answer. */
let write: ((call: Call) => Reply) | undefined;
/** Overrides the answer of the lot reads. */
let read: (() => Reply) | undefined;

beforeEach(() => {
  calls.length = 0;
  lot = LOT;
  lots = [LOT];
  write = undefined;
  read = undefined;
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
  if (call.method !== 'GET') {
    if (write) return write(call);
    lot = DISPOSED;
    return { body: DISPOSED };
  }
  if (call.path === API) return read?.() ?? paged(lots);
  if (call.path === `${API}/${LOT.lotId}`) return read?.() ?? { body: lot };
  if (call.path === '/api/v1/warehouses') return paged([{ id: LOT.warehouseId, code: 'WH1' }]);
  if (call.path === `/api/v1/warehouses/${LOT.warehouseId}`) {
    return { body: { id: LOT.warehouseId, code: 'WH1', name: 'Main' } };
  }
  if (call.path === `/api/v1/sellers/${LOT.sellerId}`) {
    return { body: { id: LOT.sellerId, companyName: 'Acme Goods' } };
  }
  if (call.path === `/api/v1/products/${LOT.productId}`) {
    return { body: { id: LOT.productId, name: 'Desk lamp' } };
  }
  return problem(404, 'RESOURCE_NOT_FOUND');
}

const sent = () => calls.filter((c) => c.method !== 'GET');
const lastList = () => calls.filter((c) => c.path === API).at(-1)?.search;

function renderApp(role: string, path = PAGE) {
  vi.mocked(useAuth).mockReturnValue(fakeAuth({ roles: [role] }));
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  renderWithProviders(
    <QueryClientProvider client={client}>
      <Notifications />
      <AppRoutes />
    </QueryClientProvider>,
    [path],
  );
  return userEvent.setup({ delay: null });
}
const detail = (role: string) => renderApp(role, `${PAGE}/${LOT.lotId}`);
const heading = () => screen.findByRole('heading', { name: 'Lot QL-000001' });

async function openDialog(user: ReturnType<typeof userEvent.setup>) {
  await user.click(await screen.findByRole('button', { name: 'Record disposal' }));
  return screen.findByRole('dialog', { name: 'Record disposal of QL-000001' });
}
const confirm = (user: ReturnType<typeof userEvent.setup>, dialog: HTMLElement) =>
  user.click(within(dialog).getByRole('button', { name: 'Confirm disposal' }));

describe('quarantine lot list', () => {
  it.each([
    ['WAREHOUSE_MANAGER', 'AWAITING_DECISION'],
    ['WAREHOUSE_WORKER', 'DISPOSAL_REQUESTED'],
    ['ADMIN', null],
  ])('starts for a %s with the status %s', async (role, status) => {
    renderApp(role);
    expect(await screen.findByRole('link', { name: 'QL-000001' })).toBeInTheDocument();
    expect(lastList()?.get('status')).toBe(status);
    expect(lastList()?.get('sort')).toBe('createdAt,desc');
  });

  it('shows the lot with its location and seller and opens it', async () => {
    const user = renderApp('WAREHOUSE_WORKER');
    const row = await screen.findByRole('row', { name: /QL-000001/ });
    expect(await within(row).findByText('WH1 / Q-01')).toBeInTheDocument();
    expect(await within(row).findByText('Acme Goods')).toBeInTheDocument();
    expect(row).not.toHaveTextContent(LOT.sellerId);
    await user.click(within(row).getByText('SKU-1'));
    expect(await heading()).toBeInTheDocument();
  });

  it('says so when the location is not known yet', async () => {
    lots = [{ ...LOT, locationCode: undefined }];
    renderApp('WAREHOUSE_WORKER');
    expect(await screen.findByText('WH1 / Not known yet')).toBeInTheDocument();
  });

  it('can show every status when the default one is empty', async () => {
    lots = [];
    const user = renderApp('WAREHOUSE_WORKER');
    expect(
      await screen.findByText('No lots with the status "To be disposed of"'),
    ).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Show all statuses' }));
    expect(await screen.findByText('No quarantine lots')).toBeInTheDocument();
    expect(lastList()?.has('status')).toBe(false);
    await user.click(screen.getByRole('button', { name: 'Clear filters' }));
    await waitFor(() => expect(lastList()?.get('status')).toBe('DISPOSAL_REQUESTED'));
  });

  it('takes the filters from the address and drops invalid IDs', async () => {
    const user = renderApp(
      'WAREHOUSE_MANAGER',
      `${PAGE}?status=DISPOSED&warehouseId=nonsense&sellerId=${LOT.sellerId}`,
    );
    await screen.findByRole('link', { name: 'QL-000001' });
    expect(lastList()?.get('status')).toBe('DISPOSED');
    expect(lastList()?.get('sellerId')).toBe(LOT.sellerId);
    expect(lastList()?.has('warehouseId')).toBe(false);
    await user.click(screen.getByRole('button', { name: 'Show all sellers' }));
    await waitFor(() => expect(lastList()?.has('sellerId')).toBe(false));
  });

  it('shows an error that can be retried', async () => {
    read = () => problem(503, 'SERVICE_UNAVAILABLE');
    const user = renderApp('WAREHOUSE_MANAGER');
    expect(await screen.findByRole('alert')).toHaveTextContent('temporarily unavailable');
    read = undefined;
    await user.click(screen.getByRole('button', { name: /try again|retry/i }));
    expect(await screen.findByRole('link', { name: 'QL-000001' })).toBeInTheDocument();
  });
});

describe('quarantine lot detail', () => {
  it('shows the lot, its decision, reasons, units and the photo count', async () => {
    detail('WAREHOUSE_WORKER');
    await heading();
    expect(screen.getByText(/Dispose of the goods/)).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'IS-000007' })).toHaveAttribute(
      'href',
      `/warehouse/inbound-shipments/${LOT.sourceShipmentId}`,
    );
    expect(screen.getByText('Does not switch on')).toBeInTheDocument();
    expect(screen.getByText('U-0001')).toBeInTheDocument();
    expect(screen.getByText(/This lot has 2 photos/)).toBeInTheDocument();
    expect(await screen.findByText('Desk lamp')).toBeInTheDocument();
    expect(await screen.findByText('WH1 - Main')).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'All lots of this seller' })).toHaveAttribute(
      'href',
      `${PAGE}?status=ALL&sellerId=${LOT.sellerId}`,
    );
    expect(document.body).not.toHaveTextContent(LOT.sellerId);
  });

  it('shows an adjustment lot that waits for the seller, without a disposal button', async () => {
    lot = {
      ...LOT,
      status: 'AWAITING_DECISION',
      decision: undefined,
      sourceType: 'ADJUSTMENT',
      sourceShipmentId: undefined,
      sourceShipmentNumber: undefined,
      locationCode: undefined,
      units: [],
      attachmentIds: [],
    };
    detail('WAREHOUSE_MANAGER');
    await heading();
    expect(screen.getByText('Stock adjustment')).toBeInTheDocument();
    expect(screen.getByText(/The seller has not decided yet/)).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Not known yet' })).toBeInTheDocument();
    expect(screen.getByText('This lot has no photos.')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Record disposal' })).not.toBeInTheDocument();
  });

  it('shows the return of a lot', async () => {
    lot = {
      ...LOT,
      status: 'RETURNED',
      decision: 'RETURN_TO_SELLER',
      returnOrderId: id('10'),
      returnCarrier: 'DHL',
      returnTrackingNumber: 'T-1',
      returnedAt: '2026-12-11T10:00:00.000Z',
      returnRecipient: {
        name: 'Ann Acme',
        phone: '+905551112233',
        email: 'ann@example.com',
        address: { line1: 'Street 1', city: 'Izmir', postalCode: '35000', country: 'TR' },
      },
    };
    detail('WAREHOUSE_WORKER');
    await heading();
    expect(screen.getByText('Street 1, 35000 Izmir, TR')).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Open the return order' })).toBeInTheDocument();
    expect(screen.getByText('T-1')).toBeInTheDocument();
  });

  it('lets an admin only look', async () => {
    detail('ADMIN');
    await heading();
    expect(screen.queryByRole('button', { name: 'Record disposal' })).not.toBeInTheDocument();
  });

  it('shows that a lot outside the scope is not found', async () => {
    read = () => problem(404, 'RESOURCE_NOT_FOUND');
    detail('WAREHOUSE_WORKER');
    expect(await screen.findByRole('alert')).toHaveTextContent('could not find');
    expect(screen.getByRole('link', { name: 'Back to quarantine' })).toBeInTheDocument();
  });

  it('does not ask for a lot with an invalid ID', async () => {
    renderApp('WAREHOUSE_WORKER', `${PAGE}/nonsense`);
    expect(await screen.findByRole('heading', { name: /not found/i })).toBeInTheDocument();
    expect(calls.some((c) => c.path.startsWith(API))).toBe(false);
  });
});

describe('recording a disposal', () => {
  it('warns that it is final, sends version and note and shows the result', async () => {
    const user = detail('WAREHOUSE_WORKER');
    const dialog = await openDialog(user);
    expect(dialog).toHaveTextContent('The whole lot is recorded as disposed of: 2 units of SKU-1.');
    expect(dialog).toHaveTextContent('This is final and cannot be undone.');
    expect(dialog).toHaveTextContent('The seller never sees it.');
    await user.type(within(dialog).getByLabelText('Staff note'), '  Sent to recycling ');
    await confirm(user, dialog);
    expect(await screen.findByText('QL-000001 was recorded as disposed of.')).toBeInTheDocument();
    expect(sent()).toHaveLength(1);
    expect(sent()[0]?.path).toBe(`${API}/${LOT.lotId}/record-disposal`);
    expect(sent()[0]?.body).toEqual({ version: 2, note: 'Sent to recycling' });
    expect(sent()[0]?.key).toMatch(/^[0-9a-f-]{36}$/);
    expect(screen.getByRole('table', { name: 'Disposal' })).toHaveTextContent('Sent to recycling');
    expect(screen.getByRole('table', { name: 'Disposal' })).toHaveTextContent('User abcdef12');
    expect(screen.queryByRole('button', { name: 'Record disposal' })).not.toBeInTheDocument();
  });

  it('leaves out an empty note and refuses one that is too long', async () => {
    const user = detail('WAREHOUSE_MANAGER');
    const dialog = await openDialog(user);
    const note = within(dialog).getByLabelText('Staff note');
    await user.click(note);
    await user.paste('x'.repeat(501));
    await confirm(user, dialog);
    expect(within(dialog).getByText('At most 500 characters')).toBeInTheDocument();
    expect(sent()).toHaveLength(0);
    await user.clear(note);
    await confirm(user, dialog);
    await waitFor(() => expect(sent()[0]?.body).toEqual({ version: 2 }));
  });

  it('shows a field error of the server at the note', async () => {
    write = () =>
      problem(422, 'VALIDATION_FAILED', [{ field: 'note', message: 'This note is not allowed' }]);
    const user = detail('WAREHOUSE_WORKER');
    const dialog = await openDialog(user);
    await confirm(user, dialog);
    expect(await within(dialog).findByText('This note is not allowed')).toBeInTheDocument();
  });

  it('sends the same key again after a lost answer', async () => {
    write = () => {
      throw new TypeError('offline');
    };
    const user = detail('WAREHOUSE_WORKER');
    const dialog = await openDialog(user);
    await confirm(user, dialog);
    expect(await within(dialog).findByRole('alert')).toHaveTextContent(
      'We could not confirm that the disposal was recorded',
    );
    expect(dialog).toHaveTextContent('does not record it twice');
    write = undefined;
    await confirm(user, dialog);
    await screen.findByText('QL-000001 was recorded as disposed of.');
    expect(sent()).toHaveLength(2);
    expect(sent()[1]?.key).toBe(sent()[0]?.key);
  });

  it('shows what is recorded when the lost request had been carried out', async () => {
    write = () => {
      lot = DISPOSED;
      throw new TypeError('offline');
    };
    const user = detail('WAREHOUSE_WORKER');
    const dialog = await openDialog(user);
    await confirm(user, dialog);
    expect(
      await within(dialog).findByText('This lot is recorded as disposed of'),
    ).toBeInTheDocument();
    expect(dialog).toHaveTextContent('Staff note: Sent to recycling');
    expect(
      within(dialog).queryByRole('button', { name: 'Confirm disposal' }),
    ).not.toBeInTheDocument();
    await user.click(within(dialog).getByRole('button', { name: 'Close' }));
  });

  it('shows the status when the lot is not awaiting a disposal any more', async () => {
    write = () => {
      lot = { ...LOT, status: 'RETURN_REQUESTED', version: 3 };
      return problem(409, 'LOT_NOT_AWAITING_DISPOSAL');
    };
    const user = detail('WAREHOUSE_WORKER');
    const dialog = await openDialog(user);
    await confirm(user, dialog);
    expect(await within(dialog).findByText('Recorded now: To be returned.')).toBeInTheDocument();
    expect(dialog).toHaveTextContent('This quarantine lot is not waiting for disposal.');
    expect(within(dialog).getByRole('button', { name: 'Confirm disposal' })).toBeDisabled();
  });

  it('asks to check a changed lot and then sends the new version with a new key', async () => {
    write = () => {
      lot = { ...LOT, version: 3 };
      return problem(409, 'CONCURRENT_MODIFICATION');
    };
    const user = detail('WAREHOUSE_MANAGER');
    let dialog = await openDialog(user);
    await confirm(user, dialog);
    expect(await within(dialog).findByText('Recorded now: To be disposed of.')).toBeInTheDocument();
    expect(dialog).toHaveTextContent('This lot was changed in the meantime');
    expect(within(dialog).getByRole('button', { name: 'Confirm disposal' })).toBeDisabled();
    await user.click(within(dialog).getByRole('button', { name: 'Cancel' }));
    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
    write = undefined;
    dialog = await openDialog(user);
    await confirm(user, dialog);
    await screen.findByText('QL-000001 was recorded as disposed of.');
    expect(sent()[1]?.body).toEqual({ version: 3 });
    expect(sent()[1]?.key).not.toBe(sent()[0]?.key);
  });

  it('says so when the lot cannot be read again', async () => {
    write = () => {
      read = () => problem(503, 'SERVICE_UNAVAILABLE');
      return problem(409, 'CONCURRENT_MODIFICATION');
    };
    const user = detail('WAREHOUSE_WORKER');
    const dialog = await openDialog(user);
    await confirm(user, dialog);
    expect(await within(dialog).findByText('We could not read the lot again.')).toBeInTheDocument();
    expect(dialog).not.toHaveTextContent('Recorded now');
    read = undefined;
    lot = DISPOSED;
    await user.click(within(dialog).getByRole('button', { name: 'Read the lot again' }));
    expect(
      await within(dialog).findByText('This lot is recorded as disposed of'),
    ).toBeInTheDocument();
  });
});
