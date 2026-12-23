import { Notifications } from '@mantine/notifications';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { act, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { useAuth } from 'react-oidc-context';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { AppRoutes } from '../routes';
import { fakeAuth } from '../test/auth';
import { renderWithProviders } from '../test/render';
import type { Product } from './types';

vi.mock('react-oidc-context', () => ({ useAuth: vi.fn(), hasAuthParams: () => false }));

const MUG: Product = {
  id: '0198c0de-0000-7000-8000-000000000001',
  sellerId: '0198c0de-0000-7000-8000-00000000000a',
  sku: 'MUG-1',
  name: 'Coffee Mug',
  description: 'Ceramic',
  weightGrams: 1350,
  lengthMm: 120,
  widthMm: 90,
  heightMm: 100,
  trackingMode: 'QUANTITY',
  trackingModeLocked: false,
  active: true,
  createdAt: '2026-12-01T10:00:00.000Z',
  updatedAt: '2026-12-02T10:00:00.000Z',
  version: 3,
};

interface Call {
  method: string;
  path: string;
  search: URLSearchParams;
  headers: Headers;
  body: Record<string, unknown> | undefined;
}
type Reply = { status?: number; body?: unknown } | Error;

const calls: Call[] = [];
let respond: (call: Call) => Reply;

const page = (content: Product[]) => ({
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
const problem = (status: number, code: string, errors?: object[]) => ({
  status,
  body: { status, code, title: code, correlationId: 'c-1', errors },
});
const sent = (method: string) => calls.filter((c) => c.method === method);
const lastList = () =>
  sent('GET')
    .filter((c) => c.path === '/api/v1/products')
    .at(-1)?.search;

function open(path: string, roles: string[]) {
  vi.mocked(useAuth).mockReturnValue(fakeAuth({ roles }));
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  renderWithProviders(
    <QueryClientProvider client={client}>
      <AppRoutes />
      <Notifications />
    </QueryClientProvider>,
    [path],
  );
  return { client };
}

/** jsdom never finishes the dropdown transition, so its options count as hidden: find them by text. */
const pickOption = async (label: string) =>
  userEvent.click(await screen.findByText(label, { selector: '[role="option"] *' }));

beforeEach(() => {
  calls.length = 0;
  respond = (call) => (call.path === '/api/v1/products' ? page([MUG]) : { body: MUG });
  vi.stubGlobal('fetch', async (request: Request) => {
    const url = new URL(request.url);
    const text = await request.text();
    const call: Call = {
      method: request.method,
      path: url.pathname,
      search: url.searchParams,
      headers: request.headers,
      body: text ? (JSON.parse(text) as Record<string, unknown>) : undefined,
    };
    calls.push(call);
    const reply = respond(call);
    if (reply instanceof Error) throw reply;
    return new Response(JSON.stringify(reply.body), {
      status: reply.status ?? 200,
      headers: { 'Content-Type': 'application/json' },
    });
  });
});

describe('product list (UC-CATALOG-002)', () => {
  it('shows own products of a seller with the token and default sort', async () => {
    open('/seller/products', ['SELLER']);
    expect(await screen.findByRole('link', { name: 'MUG-1' })).toHaveAttribute(
      'href',
      `/seller/products/${MUG.id}`,
    );
    expect(screen.getByRole('link', { name: 'Create product' })).toBeInTheDocument();
    expect(screen.queryByText('Seller ID')).not.toBeInTheDocument();
    expect(lastList()?.getAll('sort')).toEqual(['createdAt,desc']);
    expect(calls[0]?.headers.get('Authorization')).toMatch(/^Bearer /);
  });

  it('filters by text, status and tracking mode, and clears the filters', async () => {
    respond = (call) => page(call.search.has('q') ? [] : [MUG]);
    open('/seller/products', ['SELLER']);
    await screen.findByText('Coffee Mug');

    await userEvent.click(screen.getByRole('combobox', { name: 'Status' }));
    await pickOption('Inactive');
    await waitFor(() => expect(lastList()?.get('active')).toBe('false'));

    await userEvent.click(screen.getByRole('combobox', { name: 'Tracking' }));
    await pickOption('Serialized');
    await waitFor(() => expect(lastList()?.getAll('trackingMode')).toEqual(['SERIALIZED']));

    await userEvent.type(screen.getByLabelText('Search'), ' tea {Enter}');
    expect(await screen.findByText('No products match the filters')).toBeInTheDocument();
    expect(lastList()?.get('q')).toBe('tea');

    await userEvent.click(screen.getByRole('button', { name: 'Clear filters' }));
    expect(await screen.findByText('Coffee Mug')).toBeInTheDocument();
    expect(screen.getByLabelText('Search')).toHaveValue('');
    expect(lastList()?.has('active')).toBe(false);
  });

  it('sorts by a column', async () => {
    open('/seller/products', ['SELLER']);
    await screen.findByText('Coffee Mug');
    // the table keeps the current direction (desc) when the column changes
    await userEvent.click(screen.getByText('Name'));
    await waitFor(() => expect(lastList()?.getAll('sort')).toEqual(['name,desc']));
  });

  it('invites a seller without products to create one', async () => {
    respond = () => page([]);
    open('/seller/products', ['SELLER']);
    expect(await screen.findByText('No products yet')).toBeInTheDocument();
    expect(screen.getAllByRole('link', { name: 'Create product' })).toHaveLength(2);
  });

  it('shows an error with a retry', async () => {
    respond = () => problem(503, 'SERVICE_UNAVAILABLE');
    open('/seller/products', ['SELLER']);
    expect(await screen.findByRole('alert')).toHaveTextContent('temporarily unavailable');
    respond = () => page([MUG]);
    await userEvent.click(screen.getByRole('button', { name: 'Try again' }));
    expect(await screen.findByText('Coffee Mug')).toBeInTheDocument();
  });

  it.each(['WAREHOUSE_WORKER', 'WAREHOUSE_MANAGER', 'ADMIN'])(
    'is read-only for %s and can be filtered by seller',
    async (role) => {
      open('/warehouse/products', [role]);
      expect(await screen.findByText(MUG.sellerId)).toBeInTheDocument();
      expect(screen.queryByRole('link', { name: 'Create product' })).not.toBeInTheDocument();

      const filter = screen.getByLabelText('Seller ID');
      await userEvent.type(filter, 'abc{Enter}');
      expect(screen.getByText('Enter a complete seller ID')).toBeInTheDocument();
      expect(lastList()?.has('sellerId')).toBe(false);

      await userEvent.clear(filter);
      await userEvent.type(filter, `${MUG.sellerId}{Enter}`);
      await waitFor(() => expect(lastList()?.get('sellerId')).toBe(MUG.sellerId));
    },
  );

  it('opens the detail page from a row', async () => {
    open('/seller/products', ['SELLER']);
    await userEvent.click(await screen.findByText('Coffee Mug'));
    expect(await screen.findByText('1,350 g')).toBeInTheDocument();
  });
});

describe('product detail (UC-CATALOG-002, UC-CATALOG-004)', () => {
  const detail = `/seller/products/${MUG.id}`;

  it('shows a not-found message for a foreign or unknown product', async () => {
    respond = () => problem(404, 'RESOURCE_NOT_FOUND');
    open(detail, ['SELLER']);
    expect(await screen.findByRole('alert')).toHaveTextContent('could not find');
  });

  it('deactivates after confirmation and then offers to reactivate', async () => {
    respond = (call) =>
      call.method === 'POST' ? { body: { ...MUG, active: false, version: 4 } } : { body: MUG };
    open(detail, ['SELLER']);
    await userEvent.click(await screen.findByRole('button', { name: 'Deactivate' }));
    expect(sent('POST')).toHaveLength(0);
    await userEvent.click(await screen.findByRole('button', { name: 'Deactivate product' }));

    expect(await screen.findByRole('button', { name: 'Reactivate' })).toBeInTheDocument();
    expect(screen.getByText('Inactive')).toBeInTheDocument();
    expect(sent('POST')[0]).toMatchObject({
      path: `/api/v1/products/${MUG.id}/deactivate`,
      body: { version: 3 },
    });
  });

  it('reactivates an inactive product', async () => {
    const inactive = { ...MUG, active: false };
    respond = (call) => ({ body: call.method === 'POST' ? MUG : inactive });
    open(detail, ['SELLER']);
    await userEvent.click(await screen.findByRole('button', { name: 'Reactivate' }));
    await userEvent.click(await screen.findByRole('button', { name: 'Reactivate product' }));
    await waitFor(() => expect(sent('POST')[0]?.path).toMatch(/\/reactivate$/));
    expect(await screen.findByText('Active')).toBeInTheDocument();
  });

  it('explains a failed status change and reloads the product', async () => {
    respond = (call) =>
      call.method === 'POST' ? problem(409, 'CONCURRENT_MODIFICATION') : { body: MUG };
    open(detail, ['SELLER']);
    await userEvent.click(await screen.findByRole('button', { name: 'Deactivate' }));
    await userEvent.click(await screen.findByRole('button', { name: 'Deactivate product' }));
    expect(await screen.findByRole('alert')).toHaveTextContent('Someone else changed this record');
    await waitFor(() => expect(sent('GET')).toHaveLength(2));
  });

  it('never turns the open dialog into the opposite action', async () => {
    let current = MUG;
    respond = (call) =>
      call.method === 'POST' ? problem(409, 'CONCURRENT_MODIFICATION') : { body: current };
    open(detail, ['SELLER']);
    await userEvent.click(await screen.findByRole('button', { name: 'Deactivate' }));
    current = { ...MUG, active: false, version: 4 };
    await userEvent.click(await screen.findByRole('button', { name: 'Deactivate product' }));

    expect(await screen.findByText(/already deactivated this product/)).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Deactivate product' })).toBeDisabled();
    expect(screen.queryByRole('button', { name: 'Reactivate product' })).not.toBeInTheDocument();
    expect(sent('POST')).toHaveLength(1);
  });

  it.each([
    ['WAREHOUSE_WORKER', false],
    ['WAREHOUSE_MANAGER', false],
    ['ADMIN', true],
  ])('lets %s change the status: %s, and never edit', async (role, allowed) => {
    open(`/warehouse/products/${MUG.id}`, [role]);
    expect(await screen.findByText(MUG.sellerId)).toBeInTheDocument();
    expect(screen.queryByRole('link', { name: 'Edit' })).not.toBeInTheDocument();
    expect(screen.queryAllByRole('button', { name: 'Deactivate' })).toHaveLength(allowed ? 1 : 0);
  });
});

async function fillForm() {
  await userEvent.type(await screen.findByLabelText(/^SKU/), ' MUG-1 ');
  await userEvent.type(screen.getByLabelText(/^Name/), 'Coffee Mug');
  await userEvent.type(screen.getByLabelText(/^Weight/), '1350');
  await userEvent.type(screen.getByLabelText(/^Length/), '120');
  await userEvent.type(screen.getByLabelText(/^Width/), '90');
  await userEvent.type(screen.getByLabelText(/^Height/), '100');
  await userEvent.click(screen.getByRole('combobox', { name: /Tracking mode/ }));
  await pickOption('Quantity');
}
const submitCreate = () => userEvent.click(screen.getByRole('button', { name: 'Create product' }));

describe('create a product (UC-CATALOG-001)', () => {
  it('checks required fields before sending anything', async () => {
    open('/seller/products/new', ['SELLER']);
    await screen.findByLabelText(/^SKU/);
    await userEvent.type(screen.getByLabelText('Barcode'), '123');
    await submitCreate();
    expect(await screen.findByText('Enter a SKU')).toBeInTheDocument();
    expect(screen.getByText('Select a tracking mode')).toBeInTheDocument();
    expect(screen.getAllByText('Enter a whole number of at least 1')).toHaveLength(4);
    expect(screen.getByText('Enter 8, 12, 13 or 14 digits')).toBeInTheDocument();
    expect(sent('POST')).toHaveLength(0);
  });

  it('creates the product and opens it', async () => {
    respond = (call) => ({ status: call.method === 'POST' ? 201 : 200, body: MUG });
    open('/seller/products/new', ['SELLER']);
    await fillForm();
    await submitCreate();
    expect(await screen.findByText('1,350 g')).toBeInTheDocument();
    expect(sent('POST')[0]?.body).toEqual({
      sku: 'MUG-1',
      name: 'Coffee Mug',
      weightGrams: 1350,
      lengthMm: 120,
      widthMm: 90,
      heightMm: 100,
      trackingMode: 'QUANTITY',
    });
  });

  it('keeps the idempotency key for a repeated request and changes it with the content', async () => {
    respond = () => new TypeError('Failed to fetch');
    open('/seller/products/new', ['SELLER']);
    await fillForm();
    await submitCreate();
    expect(await screen.findByRole('alert')).toHaveTextContent('could not reach the server');
    await submitCreate();
    await waitFor(() => expect(sent('POST')).toHaveLength(2));
    await userEvent.type(await screen.findByLabelText(/^Name/), ' XL');
    await submitCreate();
    await waitFor(() => expect(sent('POST')).toHaveLength(3));

    const [first, second, third] = sent('POST').map((c) => c.headers.get('Idempotency-Key'));
    expect(first).toMatch(/^[0-9a-f-]{36}$/);
    expect(second).toBe(first);
    expect(third).not.toBe(first);
  });

  it('shows a duplicate SKU and server field errors at the fields', async () => {
    respond = () => problem(409, 'DUPLICATE_SKU');
    open('/seller/products/new', ['SELLER']);
    await fillForm();
    await submitCreate();
    expect(await screen.findByText('A product with this SKU already exists.')).toBeInTheDocument();
    expect(screen.getByLabelText(/^SKU/)).toBeInvalid();
    expect(screen.queryByRole('alert')).not.toBeInTheDocument();

    respond = () =>
      problem(422, 'VALIDATION_FAILED', [{ field: 'barcode', message: 'must be a valid GTIN' }]);
    await userEvent.type(screen.getByLabelText('Barcode'), '4006381333932');
    await submitCreate();
    expect(await screen.findByText('must be a valid GTIN')).toBeInTheDocument();
    expect(screen.getByLabelText('Barcode')).toBeInvalid();
  });
});

describe('edit a product (UC-CATALOG-003)', () => {
  const edit = `/seller/products/${MUG.id}/edit`;
  const save = () => userEvent.click(screen.getByRole('button', { name: 'Save changes' }));

  it('sends all fields with the loaded version; a cleared description is left out', async () => {
    respond = (call) => ({ body: call.method === 'PUT' ? { ...MUG, name: 'Tea Mug' } : MUG });
    open(edit, ['SELLER']);
    const name = await screen.findByLabelText(/^Name/);
    await userEvent.clear(name);
    await userEvent.type(name, 'Tea Mug');
    await userEvent.clear(screen.getByLabelText('Description'));
    await save();
    await waitFor(() => expect(sent('PUT')).toHaveLength(1));
    expect(sent('PUT')[0]?.body).toEqual({
      sku: 'MUG-1',
      name: 'Tea Mug',
      weightGrams: 1350,
      lengthMm: 120,
      widthMm: 90,
      heightMm: 100,
      trackingMode: 'QUANTITY',
      version: 3,
    });
    expect(await screen.findByRole('button', { name: 'Deactivate' })).toBeInTheDocument();
  });

  it('disables the tracking mode of a locked product and still saves other fields', async () => {
    respond = () => ({ body: { ...MUG, trackingModeLocked: true } });
    open(edit, ['SELLER']);
    expect(await screen.findByRole('combobox', { name: /Tracking mode/ })).toBeDisabled();
    await userEvent.type(screen.getByLabelText(/^Name/), ' XL');
    await save();
    await waitFor(() => expect(sent('PUT')[0]?.body).toMatchObject({ trackingMode: 'QUANTITY' }));
  });

  it('shows TRACKING_MODE_LOCKED at the tracking mode', async () => {
    respond = (call) =>
      call.method === 'PUT' ? problem(422, 'TRACKING_MODE_LOCKED') : { body: MUG };
    open(edit, ['SELLER']);
    await screen.findByLabelText(/^Name/);
    await save();
    expect(await screen.findByText(/can no longer be changed/)).toBeInTheDocument();
    expect(screen.getByRole('combobox', { name: /Tracking mode/ })).toBeInvalid();
  });

  it('offers to load the current product when someone else changed it', async () => {
    let current = MUG;
    respond = (call) =>
      call.method === 'PUT' && call.body?.version !== current.version
        ? problem(409, 'CONCURRENT_MODIFICATION')
        : { body: current };
    open(edit, ['SELLER']);
    await screen.findByLabelText(/^Name/);
    current = { ...MUG, name: 'Changed elsewhere', version: 4 };
    await save();
    const alert = await screen.findByRole('alert');
    expect(alert).toHaveTextContent('Someone else changed this record');

    await userEvent.click(within(alert).getByRole('button', { name: /reload/ }));
    await waitFor(() => expect(screen.getByLabelText(/^Name/)).toHaveValue('Changed elsewhere'));
    await save();
    await waitFor(() => expect(sent('PUT').at(-1)?.body).toMatchObject({ version: 4 }));
    expect(await screen.findByRole('button', { name: 'Deactivate' })).toBeInTheDocument();
  });

  it('says so when the current product cannot be loaded', async () => {
    respond = (call) =>
      call.method === 'PUT' ? problem(409, 'CONCURRENT_MODIFICATION') : { body: MUG };
    open(edit, ['SELLER']);
    await userEvent.type(await screen.findByLabelText(/^Name/), ' typed');
    await save();
    const reload = await screen.findByRole('button', { name: /reload/ });
    respond = () => problem(503, 'SERVICE_UNAVAILABLE');
    await userEvent.click(reload);
    expect(await screen.findByText(/could not be loaded/)).toBeInTheDocument();
    expect(screen.getByLabelText(/^Name/)).toHaveValue(`${MUG.name} typed`);
  });

  it('keeps the typed text when a background refetch fails', async () => {
    const { client } = open(edit, ['SELLER']);
    const name = await screen.findByLabelText(/^Name/);
    await userEvent.type(name, ' typed');
    respond = () => problem(503, 'SERVICE_UNAVAILABLE');
    await act(() => client.refetchQueries());
    expect(sent('GET')).toHaveLength(2);
    expect(screen.getByLabelText(/^Name/)).toHaveValue('Coffee Mug typed');
  });

  it('shows an error when the product cannot be loaded', async () => {
    respond = () => problem(404, 'RESOURCE_NOT_FOUND');
    open(edit, ['SELLER']);
    expect(await screen.findByRole('alert')).toHaveTextContent('could not find');
  });
});
