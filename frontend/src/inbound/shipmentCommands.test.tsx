import { MantineProvider } from '@mantine/core';
import { Notifications, notifications } from '@mantine/notifications';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { act, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { useAuth } from 'react-oidc-context';
import { createMemoryRouter, RouterProvider } from 'react-router-dom';
import { StrictMode, type ReactNode } from 'react';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import type { Product } from '../products/types';
import { AppRoutes } from '../routes';
import { fakeAuth } from '../test/auth';
import { theme } from '../theme';
import type { Shipment, ShipmentStatus } from './types';

vi.mock('react-oidc-context', () => ({ useAuth: vi.fn(), hasAuthParams: () => false }));

const ID = '0198c0de-0000-7000-8000-000000000101';
const API = '/api/v1/inbound-shipments';
const BASE = '/seller/inbound-shipments';

const product = (n: number, sku: string, name: string, mode: Product['trackingMode']): Product => ({
  id: `0198c0de-0000-7000-8000-00000000000${n}`,
  sellerId: '0198c0de-0000-7000-8000-00000000000a',
  sku,
  name,
  weightGrams: 100,
  lengthMm: 10,
  widthMm: 10,
  heightMm: 10,
  trackingMode: mode,
  trackingModeLocked: false,
  active: true,
  createdAt: '2026-12-01T10:00:00.000Z',
  updatedAt: '2026-12-01T10:00:00.000Z',
  version: 0,
});
const MUG = product(1, 'MUG-1', 'Coffee Mug', 'QUANTITY');
const CAM = product(2, 'CAM-1', 'Camera', 'SERIALIZED');

const OLD_ADDRESS = { line1: '1 Dock Road', city: 'Ankara', country: 'TR' };
const NEW_ADDRESS = { line1: '9 Harbour Way', city: 'Izmir', country: 'TR' };

const line = (n: number) => ({
  id: `l-${n}`,
  lineNo: n,
  productId: n === 1 ? MUG.id : `p-${n}`,
  sku: n === 1 ? 'MUG-1' : `SKU-${n}`,
  productName: n === 1 ? 'Coffee Mug' : `Product ${n}`,
  trackingMode: 'QUANTITY' as const,
  expectedQuantity: 10,
  putAwayQuantity: 0,
  rejections: [],
  attachmentIds: [],
  units: [],
});

const DRAFT: Shipment = {
  id: ID,
  shipmentNumber: 'IN-00000101',
  status: 'DRAFT',
  expectedArrivalDate: '2099-01-10',
  shipTo: OLD_ADDRESS,
  lines: [line(1)],
  packages: [{ id: 'k-1', packageNo: 1, carrier: 'UPS', receiptFlags: [] }],
  createdAt: '2026-12-01T10:00:00.000Z',
  version: 3,
};

interface Call {
  method: string;
  path: string;
  search: URLSearchParams;
  headers: Headers;
  body: Record<string, unknown> | undefined;
}
type Reply = { status?: number; body?: unknown } | Error | Promise<never>;

const calls: Call[] = [];
let shipment: Shipment;
let products: Product[];
/** Overrides the default answers; undefined falls through to them. */
let respond: (call: Call) => Reply | undefined;

const pageOf = (content: unknown[]) => ({
  body: {
    content,
    page: { number: 0, size: 20, totalElements: content.length, totalPages: 1 },
  },
});
const problem = (status: number, code: string, errors?: [string, string][]) => ({
  status,
  body: {
    status,
    code,
    title: code,
    correlationId: 'c-1',
    errors: errors?.map(([field, message]) => ({ field, code, message })),
  },
});

function defaults(call: Call): Reply {
  if (call.path === '/api/v1/products') return pageOf(products);
  if (call.method === 'GET') return call.path === API ? pageOf([]) : { body: shipment };
  const version = shipment.version + 1;
  if (call.path === API) shipment = { ...shipment, version: 0 };
  else if (call.path.endsWith('/submit')) shipment = { ...shipment, status: 'SUBMITTED', version };
  else if (call.path.endsWith('/cancel')) shipment = { ...shipment, status: 'CANCELLED', version };
  else shipment = { ...shipment, version };
  return { status: call.path === API ? 201 : 200, body: shipment };
}

const sent = (method: string, suffix = '') =>
  calls.filter((c) => c.method === method && c.path.endsWith(suffix) && c.path.startsWith(API));

beforeEach(() => {
  calls.length = 0;
  shipment = DRAFT;
  products = [MUG, CAM];
  respond = () => undefined;
  notifications.clean();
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
    const reply = await (respond(call) ?? defaults(call));
    if (reply instanceof Error) throw reply;
    return new Response(JSON.stringify(reply.body), {
      status: reply.status ?? 200,
      headers: { 'Content-Type': 'application/json' },
    });
  });
});

function open(path: string, strict = false) {
  vi.mocked(useAuth).mockReturnValue(fakeAuth({ roles: ['SELLER'] }));
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  // a data router, as in App.tsx: leaving a changed form is blocked by the router
  const router = createMemoryRouter([{ path: '*', element: <AppRoutes /> }], {
    initialEntries: [path],
  });
  const Wrapper = strict ? StrictMode : ({ children }: { children: ReactNode }) => children;
  render(
    <Wrapper>
      <MantineProvider theme={theme} env="test">
        <Notifications />
        <QueryClientProvider client={client}>
          <RouterProvider router={router} />
        </QueryClientProvider>
      </MantineProvider>
    </Wrapper>,
  );
  return router;
}

const user = () => userEvent.setup();
const button = (name: string) => screen.getByRole('button', { name });
const quantity = (sku: string) => screen.getByLabelText(`Expected quantity of ${sku}`);

async function addProduct(label: string) {
  await userEvent.click(screen.getByRole('combobox', { name: 'Add product' }));
  await userEvent.click(await screen.findByRole('option', { name: label }));
}

describe('create a draft (UC-INBOUND-001)', () => {
  it('sends lines, packages and date with a key and shows the draft with its address', async () => {
    const router = open(BASE);
    await userEvent.click(await screen.findByRole('link', { name: 'New shipment' }));
    await screen.findByRole('heading', { name: 'New inbound shipment' });

    await addProduct('MUG-1 · Coffee Mug');
    await userEvent.type(quantity('MUG-1'), '25');
    await userEvent.click(button('Add package'));
    await userEvent.click(button('Add package'));
    await userEvent.type(screen.getByLabelText('Carrier of package 1'), ' UPS ');
    await userEvent.type(screen.getByLabelText('Tracking number of package 1'), '1Z999');
    fireEvent.change(screen.getByLabelText('Expected arrival date'), {
      target: { value: '2099-02-01' },
    });
    await userEvent.click(button('Save draft'));

    expect(await screen.findByRole('heading', { name: 'IN-00000101' })).toBeInTheDocument();
    expect(screen.getByText('1 Dock Road, Ankara, TR')).toBeInTheDocument();
    expect(router.state.location.pathname).toBe(`${BASE}/${ID}`);
    const [post] = sent('POST');
    expect(post?.body).toEqual({
      lines: [{ productId: MUG.id, expectedQuantity: 25 }],
      packages: [{ carrier: 'UPS', trackingNumber: '1Z999' }, {}],
      expectedArrivalDate: '2099-02-01',
    });
    expect(post?.headers.get('Idempotency-Key')).toMatch(/^[0-9a-f-]{36}$/);
    expect(screen.queryByText('Discard your changes?')).not.toBeInTheDocument();
  });

  it('saves an empty draft, once also on a double click', async () => {
    open(`${BASE}/new`);
    await userEvent.dblClick(await screen.findByRole('button', { name: 'Save draft' }));
    await screen.findByRole('heading', { name: 'IN-00000101' });
    expect(sent('POST')).toHaveLength(1);
    expect(sent('POST')[0]?.body).toEqual({ lines: [], packages: [] });
  });

  it('repeats a lost request with the same key and uses a new key for new content', async () => {
    respond = (c) => (c.method === 'POST' ? new TypeError('offline') : undefined);
    open(`${BASE}/new`);
    await userEvent.click(await screen.findByRole('button', { name: 'Save draft' }));
    expect(await screen.findByRole('alert')).toHaveTextContent('could not reach the server');

    await userEvent.click(button('Save draft'));
    await waitFor(() => expect(sent('POST')).toHaveLength(2));
    await userEvent.click(button('Add package'));
    await userEvent.click(button('Save draft'));
    await waitFor(() => expect(sent('POST')).toHaveLength(3));
    // back to the first content: that attempt may have arrived, so its key is used again
    await userEvent.click(button('Remove package 1'));
    await userEvent.click(button('Save draft'));
    await waitFor(() => expect(sent('POST')).toHaveLength(4));

    const [first, second, third, fourth] = sent('POST').map((c) =>
      c.headers.get('Idempotency-Key'),
    );
    expect(second).toBe(first);
    expect(third).not.toBe(first);
    expect(fourth).toBe(first);
  });

  it('checks quantities and lengths before sending', async () => {
    open(`${BASE}/new`);
    await screen.findByRole('button', { name: 'Save draft' });
    await addProduct('MUG-1 · Coffee Mug');
    await addProduct('CAM-1 · Camera');
    await userEvent.type(quantity('CAM-1'), '2001');
    await userEvent.click(button('Add package'));
    fireEvent.change(screen.getByLabelText('Carrier of package 1'), {
      target: { value: 'x'.repeat(101) },
    });
    await userEvent.click(button('Save draft'));
    expect(screen.getByText('Enter a whole number of at least 1')).toBeInTheDocument();
    expect(screen.getByText('At most 2,000 for a serialized product')).toBeInTheDocument();
    expect(screen.getByText('At most 100 characters')).toBeInTheDocument();

    await userEvent.type(quantity('MUG-1'), '100001');
    await userEvent.click(button('Save draft'));
    expect(screen.getByText('At most 100,000')).toBeInTheDocument();
    expect(sent('POST')).toHaveLength(0);
  });

  it('shows the errors of the server at their fields', async () => {
    respond = (c) =>
      c.method === 'POST'
        ? problem(422, 'VALIDATION_FAILED', [
            ['lines[0].productId', 'The product is not active.'],
            ['lines[0].expectedQuantity', 'Quantity refused'],
            ['packages[0].carrier', 'Carrier refused'],
            ['expectedArrivalDate', 'must be today or later'],
            ['lines', 'Too many lines'],
            ['packages', 'Too many packages'],
          ])
        : undefined;
    open(`${BASE}/new`);
    await screen.findByRole('button', { name: 'Save draft' });
    await addProduct('MUG-1 · Coffee Mug');
    await userEvent.type(quantity('MUG-1'), '1');
    await userEvent.click(button('Add package'));
    await userEvent.click(button('Save draft'));

    expect(await screen.findByText('The product is not active.')).toBeInTheDocument();
    expect(screen.getByText('Too many lines')).toBeInTheDocument();
    expect(screen.getByText('Too many packages')).toBeInTheDocument();
    expect(quantity('MUG-1')).toHaveAccessibleDescription('Quantity refused');
    expect(screen.getByLabelText('Carrier of package 1')).toHaveAccessibleDescription(
      'Carrier refused',
    );
    expect(screen.getByLabelText('Expected arrival date')).toHaveAccessibleDescription(
      /must be today or later/,
    );
    expect(screen.queryByRole('alert')).not.toBeInTheDocument();
  });

  it.each([
    ['NO_RECEIVING_WAREHOUSE', 'No receiving address is currently available'],
    ['PRODUCT_NOT_FOUND', 'A selected product could not be found.'],
    ['DUPLICATE_PRODUCT_LINE', 'more than one line'],
    ['TOO_MANY_UNITS', 'at most 2,000 units'],
    ['IDEMPOTENCY_KEY_IN_PROGRESS', 'still being processed'],
  ])('explains %s', async (code, message) => {
    respond = (c) => (c.method === 'POST' ? problem(422, code) : undefined);
    open(`${BASE}/new`);
    await userEvent.click(await screen.findByRole('button', { name: 'Save draft' }));
    expect(await screen.findByRole('alert')).toHaveTextContent(message);
  });

  it('searches active products on the server and offers each product once', async () => {
    open(`${BASE}/new`);
    await screen.findByRole('button', { name: 'Save draft' });
    await addProduct('MUG-1 · Coffee Mug');
    const search = screen.getByRole('combobox', { name: 'Add product' });
    expect(search).toHaveValue('');
    expect(search).toHaveFocus();
    await userEvent.click(search);
    expect(screen.queryByRole('option', { name: /MUG-1/ })).not.toBeInTheDocument();
    // a barcode is in neither SKU nor name: the list must not be filtered again in the browser
    await userEvent.type(search, '4006381333931{Enter}');
    await waitFor(() => {
      const last = calls.filter((c) => c.path === '/api/v1/products').at(-1);
      expect(last?.search.get('q')).toBe('4006381333931');
      expect(last?.search.get('active')).toBe('true');
    });
    expect(screen.getByRole('option', { name: 'CAM-1 · Camera' })).toBeInTheDocument();
    expect(sent('POST')).toHaveLength(0);
  });

  it('points a seller without products to the product form', async () => {
    products = [];
    open(`${BASE}/new`);
    expect(await screen.findByRole('link', { name: 'Create a product' })).toHaveAttribute(
      'href',
      '/seller/products/new',
    );
  });

  it('offers to load the products again after a failure', async () => {
    respond = (c) =>
      c.path === '/api/v1/products' ? problem(503, 'SERVICE_UNAVAILABLE') : undefined;
    open(`${BASE}/new`);
    const retry = await screen.findByRole('button', { name: 'Load products again' });
    expect(screen.getByText(/temporarily unavailable/)).toBeInTheDocument();
    respond = () => undefined;
    await userEvent.click(retry);
    await waitFor(() => expect(retry).not.toBeInTheDocument());
  });
});

describe('unsaved changes', () => {
  it('asks before leaving a changed form and not before leaving an unchanged one', async () => {
    const router = open(`${BASE}/new`);
    await userEvent.click(await screen.findByRole('link', { name: 'Cancel' }));
    await waitFor(() => expect(router.state.location.pathname).toBe(BASE));

    await act(() => router.navigate(`${BASE}/new`));
    await userEvent.click(await screen.findByRole('button', { name: 'Add package' }));
    await userEvent.click(screen.getByRole('link', { name: 'Cancel' }));
    expect(await screen.findByText('Discard your changes?')).toBeInTheDocument();
    await userEvent.click(button('Keep editing'));
    expect(router.state.location.pathname).toBe(`${BASE}/new`);
    expect(screen.getByLabelText('Carrier of package 1')).toBeInTheDocument();

    // also the links of the app shell
    await userEvent.click(screen.getAllByRole('link', { name: 'Products' })[0] as HTMLElement);
    await userEvent.click(await screen.findByRole('button', { name: 'Discard changes' }));
    await waitFor(() => expect(router.state.location.pathname).toBe('/seller/products'));
  });

  it('lets the browser ask before a reload only while there are changes', async () => {
    open(`${BASE}/new`);
    await screen.findByRole('button', { name: 'Add package' });
    const unload = () => {
      const event = new Event('beforeunload', { cancelable: true });
      window.dispatchEvent(event);
      return event.defaultPrevented;
    };
    expect(unload()).toBe(false);
    await userEvent.click(button('Add package'));
    expect(unload()).toBe(true);
  });
});

describe('edit a draft (UC-INBOUND-002)', () => {
  const edit = `${BASE}/${ID}/edit`;

  it('sends the whole content with the version that was opened', async () => {
    open(`${BASE}/${ID}`);
    await userEvent.click(await screen.findByRole('link', { name: 'Edit' }));
    await screen.findByRole('heading', { name: 'Edit IN-00000101' });
    fireEvent.change(screen.getByLabelText('Expected arrival date'), { target: { value: '' } });
    await userEvent.clear(quantity('MUG-1'));
    await userEvent.type(quantity('MUG-1'), '12');
    await userEvent.click(button('Save changes'));
    expect(await screen.findByRole('heading', { name: 'IN-00000101' })).toBeInTheDocument();
    expect(sent('PUT')[0]?.body).toEqual({
      lines: [{ productId: MUG.id, expectedQuantity: 12 }],
      packages: [{ carrier: 'UPS' }],
      version: 3,
    });
  });

  it('keeps the typed input on a conflict until the seller reloads', async () => {
    respond = (c) => (c.method === 'PUT' ? problem(409, 'CONCURRENT_MODIFICATION') : undefined);
    open(edit);
    await userEvent.click(await screen.findByRole('button', { name: 'Add package' }));
    await userEvent.click(button('Save changes'));
    expect(await screen.findByRole('alert')).toHaveTextContent('changed in the meantime');
    expect(screen.getByLabelText('Carrier of package 2')).toBeInTheDocument();

    shipment = { ...DRAFT, lines: [line(2)], version: 4 };
    await userEvent.click(button('Discard my changes and reload'));
    expect(await screen.findByLabelText('Expected quantity of SKU-2')).toBeInTheDocument();
    expect(screen.queryByLabelText('Carrier of package 2')).not.toBeInTheDocument();
    respond = () => undefined;
    await userEvent.click(button('Save changes'));
    await waitFor(() => expect(sent('PUT')).toHaveLength(2));
    expect(sent('PUT')[1]?.body?.version).toBe(4);
  });

  it('closes the form when the shipment is no longer a draft', async () => {
    respond = (c) => (c.method === 'PUT' ? problem(409, 'INVALID_STATE_TRANSITION') : undefined);
    open(edit);
    await userEvent.click(await screen.findByRole('button', { name: 'Save changes' }));
    await screen.findByRole('alert');
    shipment = { ...DRAFT, status: 'SUBMITTED', version: 4 };
    await userEvent.click(button('Discard my changes and reload'));
    expect(await screen.findByText('Only a draft can be edited.')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Save changes' })).not.toBeInTheDocument();
  });

  it('stops at the limits of 100 lines and 50 packages', async () => {
    shipment = {
      ...DRAFT,
      lines: Array.from({ length: 100 }, (_, i) => line(i + 1)),
      packages: Array.from({ length: 50 }, (_, i) => ({
        id: `k-${i}`,
        packageNo: i + 1,
        receiptFlags: [],
      })),
    };
    open(edit);
    expect(await screen.findByRole('button', { name: 'Add package' })).toBeDisabled();
    expect(screen.getByRole('combobox', { name: 'Add product' })).toBeDisabled();
    expect(screen.getByText('A shipment can hold 100 products.')).toBeInTheDocument();
  }, 20000);

  it('shows not found with a way back', async () => {
    respond = (c) => (c.path === `${API}/${ID}` ? problem(404, 'RESOURCE_NOT_FOUND') : undefined);
    open(edit);
    expect(await screen.findByRole('alert')).toHaveTextContent('could not find');
    expect(screen.getByRole('link', { name: 'Back to inbound shipments' })).toBeInTheDocument();
  });
});

describe('actions per status', () => {
  it.each<[ShipmentStatus, boolean, boolean, boolean]>([
    ['DRAFT', true, true, true],
    ['SUBMITTED', false, false, true],
    ['RECEIVED', false, false, false],
    ['INSPECTED', false, false, false],
    ['COMPLETED', false, false, false],
    ['CANCELLED', false, false, false],
  ])('%s offers edit %s, submit %s, cancel %s', async (status, edit, submit, cancel) => {
    shipment = { ...DRAFT, status };
    open(`${BASE}/${ID}`);
    await screen.findByRole('heading', { name: 'IN-00000101' });
    expect(screen.queryByRole('link', { name: 'Edit' }) !== null).toBe(edit);
    expect(screen.queryByRole('button', { name: 'Submit' }) !== null).toBe(submit);
    expect(screen.queryByRole('button', { name: 'Cancel shipment' }) !== null).toBe(cancel);
  });
});

async function openDialog(name: 'Submit' | 'Cancel shipment') {
  await userEvent.click(await screen.findByRole('button', { name }));
  return screen.findByRole('dialog');
}

describe('submit (UC-INBOUND-003)', () => {
  const detail = `${BASE}/${ID}`;
  const confirm = () => userEvent.click(button('Submit shipment'));

  it('submits the version the seller saw, once, and notices nothing for the same address', async () => {
    open(detail);
    await openDialog('Submit');
    await user().dblClick(button('Submit shipment'));
    expect(await screen.findByText('IN-00000101 was submitted.')).toBeInTheDocument();
    expect(sent('POST', '/submit')).toHaveLength(1);
    expect(sent('POST', '/submit')[0]?.body).toEqual({ version: 3 });
    expect(screen.queryByRole('button', { name: 'Submit' })).not.toBeInTheDocument();
    expect(screen.queryByText('The shipping address changed')).not.toBeInTheDocument();
  });

  it('notices a changed shipping address (A1)', async () => {
    respond = (c) => {
      if (!c.path.endsWith('/submit')) return undefined;
      shipment = { ...shipment, status: 'SUBMITTED', shipTo: NEW_ADDRESS, version: 4 };
      return { body: shipment };
    };
    open(detail);
    await openDialog('Submit');
    await confirm();
    expect(await screen.findByText('The shipping address changed')).toBeInTheDocument();
    expect(screen.getByText(/Send the packages to the new address/)).toHaveTextContent(
      '9 Harbour Way, Izmir, TR',
    );
  });

  it('notices it also when the answer of the submit was lost', async () => {
    respond = (c) => {
      if (!c.path.endsWith('/submit')) return undefined;
      shipment = { ...shipment, status: 'SUBMITTED', shipTo: NEW_ADDRESS, version: 4 };
      return new TypeError('offline');
    };
    open(detail);
    await openDialog('Submit');
    await confirm();
    expect(await screen.findByText('The shipping address changed')).toBeInTheDocument();
    expect(button('Submit shipment')).toBeDisabled();
    const dialog = screen.getByRole('dialog');
    expect(within(dialog).getByRole('alert')).toHaveTextContent(
      'This shipment is submitted. There is nothing left to do.',
    );
    expect(dialog).not.toHaveTextContent('not submitted');
  });

  it('names the lines and fields the server refuses (E6 to E9)', async () => {
    respond = (c) =>
      c.path.endsWith('/submit')
        ? problem(422, 'PRODUCT_INACTIVE', [['lines[0].productId', 'The product is not active.']])
        : undefined;
    open(detail);
    const dialog = await openDialog('Submit');
    await confirm();
    const alert = await within(dialog).findByRole('alert');
    expect(alert).toHaveTextContent('A selected product is no longer active.');
    expect(alert).toHaveTextContent('Line 1 (MUG-1): The product is not active.');

    respond = (c) =>
      c.path.endsWith('/submit')
        ? problem(422, 'VALIDATION_FAILED', [
            ['lines', 'At least one product is required.'],
            ['packages', 'At least one package is required.'],
            ['expectedArrivalDate', 'must be today or later'],
          ])
        : undefined;
    await confirm();
    await waitFor(() =>
      expect(within(dialog).getByRole('alert')).toHaveTextContent(
        'Products: At least one product is required.Packages: At least one package is required.' +
          'Expected arrival date: must be today or later',
      ),
    );
  });

  it.each([
    ['EXPECTED_ARRIVAL_DATE_REQUIRED', 'Enter the expected arrival date.'],
    ['NO_RECEIVING_WAREHOUSE', 'No receiving address is currently available'],
  ])('explains %s', async (code, message) => {
    respond = (c) => (c.path.endsWith('/submit') ? problem(422, code) : undefined);
    open(detail);
    const dialog = await openDialog('Submit');
    await confirm();
    expect(await within(dialog).findByRole('alert')).toHaveTextContent(message);
  });

  it('reloads after a conflict and does not send the new version unseen', async () => {
    respond = (c) => {
      if (!c.path.endsWith('/submit')) return undefined;
      shipment = { ...shipment, version: 4 };
      return problem(409, 'CONCURRENT_MODIFICATION');
    };
    open(detail);
    await openDialog('Submit');
    await confirm();
    expect(await screen.findByText(/Close this dialog and check it/)).toBeInTheDocument();
    expect(button('Submit shipment')).toBeDisabled();

    respond = () => undefined;
    await userEvent.click(button('Close'));
    await openDialog('Submit');
    await confirm();
    await waitFor(() => expect(sent('POST', '/submit')).toHaveLength(2));
    expect(sent('POST', '/submit')[1]?.body).toEqual({ version: 4 });
  });
});

describe('cancel (UC-INBOUND-004)', () => {
  const detail = `${BASE}/${ID}`;

  it.each<[ShipmentStatus, string, Record<string, unknown>]>([
    ['DRAFT', '', { version: 3 }],
    ['SUBMITTED', ' Sent by mistake ', { version: 3, reason: 'Sent by mistake' }],
  ])('cancels a %s shipment once', async (status, reason, body) => {
    shipment = { ...DRAFT, status };
    open(detail);
    await openDialog('Cancel shipment');
    if (reason) await userEvent.type(screen.getByLabelText('Reason'), reason);
    await user().dblClick(button('Confirm cancellation'));
    expect(await screen.findByText('IN-00000101 was cancelled.')).toBeInTheDocument();
    expect(sent('POST', '/cancel')).toHaveLength(1);
    expect(sent('POST', '/cancel')[0]?.body).toEqual(body);
    expect(screen.queryByRole('button', { name: 'Cancel shipment' })).not.toBeInTheDocument();
  });

  it('limits the reason and shows the error of the server at the field', async () => {
    respond = (c) =>
      c.path.endsWith('/cancel')
        ? problem(422, 'VALIDATION_FAILED', [['reason', 'Reason refused']])
        : undefined;
    open(detail);
    await openDialog('Cancel shipment');
    const reason = screen.getByLabelText('Reason');
    fireEvent.change(reason, { target: { value: 'x'.repeat(1001) } });
    await userEvent.click(button('Confirm cancellation'));
    expect(screen.getByText('At most 1000 characters')).toBeInTheDocument();
    expect(sent('POST', '/cancel')).toHaveLength(0);

    fireEvent.change(reason, { target: { value: 'ok' } });
    await userEvent.click(button('Confirm cancellation'));
    expect(await screen.findByText('Reason refused')).toBeInTheDocument();
  });

  it('cannot be confirmed any more when the shipment was received meanwhile', async () => {
    shipment = { ...DRAFT, status: 'SUBMITTED' };
    respond = (c) => {
      if (!c.path.endsWith('/cancel')) return undefined;
      shipment = { ...shipment, status: 'RECEIVED', version: 4 };
      return problem(409, 'INVALID_STATE_TRANSITION');
    };
    open(detail);
    const dialog = await openDialog('Cancel shipment');
    await userEvent.click(button('Confirm cancellation'));
    expect(await within(dialog).findByText(/Close this dialog and check it/)).toBeInTheDocument();
    expect(dialog).toHaveTextContent('not possible in the current state');
    expect(button('Confirm cancellation')).toBeDisabled();
    await userEvent.click(button('Keep shipment'));
    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
    expect(screen.queryByRole('button', { name: 'Cancel shipment' })).not.toBeInTheDocument();
  });
});

/** A request that is answered when the test says so. */
function held(method: string) {
  let release: (reply?: Reply) => void = () => {};
  const answer = new Promise<Reply | undefined>((resolve) => {
    release = resolve;
  });
  respond = (c) =>
    c.method === method ? (answer.then((r) => r ?? defaults(c)) as Promise<never>) : undefined;
  return (reply?: Reply) => act(async () => release(reply));
}

describe('while a draft is being saved', () => {
  it.each([false, true])(
    'redirects when the form is still open (StrictMode %s)',
    async (strict) => {
      const release = held('POST');
      const router = open(`${BASE}/new`, strict);
      await userEvent.click(await screen.findByRole('button', { name: 'Save draft' }));
      await release();
      await waitFor(() => expect(router.state.location.pathname).toBe(`${BASE}/${ID}`));
    },
  );

  it.each([false, true])(
    'stays on the page the seller went to and reports the save (StrictMode %s)',
    async (strict) => {
      const release = held('POST');
      const router = open(`${BASE}/new`, strict);
      await userEvent.click(await screen.findByRole('button', { name: 'Add package' }));
      await userEvent.click(button('Save draft'));
      await userEvent.click(screen.getByRole('link', { name: 'Cancel' }));
      expect(await screen.findByText(/still being saved/)).toBeInTheDocument();
      await userEvent.click(button('Discard changes'));
      await waitFor(() => expect(router.state.location.pathname).toBe(BASE));
      await release();
      expect(await screen.findByText('Draft IN-00000101 was created.')).toBeInTheDocument();
      expect(router.state.location.pathname).toBe(BASE);
    },
  );

  it('does the same for an edit', async () => {
    const release = held('PUT');
    const router = open(`${BASE}/${ID}/edit`);
    await userEvent.click(await screen.findByRole('button', { name: 'Add package' }));
    await userEvent.click(button('Save changes'));
    await userEvent.click(screen.getByRole('link', { name: 'Cancel' }));
    await userEvent.click(await screen.findByRole('button', { name: 'Discard changes' }));
    await act(() => router.navigate(BASE));
    await release();
    expect(await screen.findByText('IN-00000101 was saved.')).toBeInTheDocument();
    expect(router.state.location.pathname).toBe(BASE);
  });

  it('locks the fields, then gives back the focus and shows the errors at them', async () => {
    const release = held('PUT');
    open(`${BASE}/${ID}/edit`);
    const input = await screen.findByLabelText('Expected quantity of MUG-1');
    await userEvent.type(input, '{Enter}');
    await waitFor(() => expect(sent('PUT')).toHaveLength(1));
    expect(input).toBeDisabled();
    expect(screen.getByLabelText('Expected arrival date')).toBeDisabled();
    expect(screen.getByRole('combobox', { name: 'Add product' })).toBeDisabled();
    expect(button('Add package')).toBeDisabled();
    expect(button('Remove MUG-1')).toBeDisabled();
    expect(screen.getByRole('link', { name: 'Cancel' })).not.toHaveAttribute('data-disabled');
    // a browser drops the focus of a disabled field, jsdom does not
    act(() => input.blur());

    await release(
      problem(422, 'VALIDATION_FAILED', [['lines[0].expectedQuantity', 'Quantity refused']]),
    );
    await waitFor(() => expect(input).toBeEnabled());
    expect(input).toHaveFocus();
    expect(input).toHaveAccessibleDescription('Quantity refused');
  });

  it('stays locked after a double click until the save has ended', async () => {
    const release = held('POST');
    open(`${BASE}/new`);
    await userEvent.dblClick(await screen.findByRole('button', { name: 'Save draft' }));
    expect(button('Add package')).toBeDisabled();
    expect(sent('POST')).toHaveLength(1);
    await release(problem(422, 'NO_RECEIVING_WAREHOUSE'));
    expect(button('Add package')).toBeEnabled();
  });

  it('keeps a server error on its row when a row above is removed', async () => {
    shipment = { ...DRAFT, lines: [line(1), line(2)] };
    respond = (c) =>
      c.method === 'PUT'
        ? problem(422, 'VALIDATION_FAILED', [['lines[1].expectedQuantity', 'Quantity refused']])
        : undefined;
    open(`${BASE}/${ID}/edit`);
    await userEvent.click(await screen.findByRole('button', { name: 'Save changes' }));
    await screen.findByText('Quantity refused');
    await userEvent.click(button('Remove MUG-1'));
    expect(quantity('SKU-2')).toHaveAccessibleDescription('Quantity refused');
  });
});

describe('failures without a definite answer', () => {
  it.each<[string, Reply]>([
    ['no answer', new TypeError('offline')],
    ['a server error', problem(503, 'SERVICE_UNAVAILABLE')],
  ])('does not claim that nothing was saved after %s', async (_name, reply) => {
    respond = (c) => (c.method === 'POST' ? reply : undefined);
    open(`${BASE}/new`);
    await userEvent.click(await screen.findByRole('button', { name: 'Save draft' }));
    const alert = await screen.findByRole('alert');
    expect(alert).toHaveTextContent('We could not confirm that the shipment was saved');
    expect(alert).toHaveTextContent('does not create a second shipment');
  });

  it('does not blame someone else for a conflict after a lost save', async () => {
    let puts = 0;
    respond = (c) => {
      if (c.method !== 'PUT') return undefined;
      puts += 1;
      return puts === 1 ? new TypeError('offline') : problem(409, 'CONCURRENT_MODIFICATION');
    };
    open(`${BASE}/${ID}/edit`);
    await userEvent.click(await screen.findByRole('button', { name: 'Save changes' }));
    expect(await screen.findByRole('alert')).toHaveTextContent('could not confirm');
    await userEvent.click(button('Save changes'));
    expect(await screen.findByText(/possibly by an earlier attempt of yours/)).toBeInTheDocument();
    expect(screen.getByRole('alert')).not.toHaveTextContent('Someone else');
  });

  it.each([
    ['Submit', 'Submit shipment', 'submitted'],
    ['Cancel shipment', 'Confirm cancellation', 'cancelled'],
  ] as const)('%s: says that the outcome is not known', async (action, confirm, done) => {
    respond = (c) => (c.method === 'POST' ? new TypeError('offline') : undefined);
    open(`${BASE}/${ID}`);
    const dialog = await openDialog(action);
    await userEvent.click(button(confirm));
    const alert = await within(dialog).findByRole('alert');
    expect(alert).toHaveTextContent(`We could not confirm that the shipment was ${done}`);
    expect(alert).toHaveTextContent('Check the shipment before you try again.');
  });

  it('says that the shipment is cancelled when the lost answer had done it', async () => {
    respond = (c) => {
      if (!c.path.endsWith('/cancel')) return undefined;
      shipment = { ...shipment, status: 'CANCELLED', version: 4 };
      return new TypeError('offline');
    };
    open(`${BASE}/${ID}`);
    const dialog = await openDialog('Cancel shipment');
    await userEvent.click(button('Confirm cancellation'));
    expect(await within(dialog).findByText(/This shipment is cancelled/)).toBeInTheDocument();
    expect(dialog).not.toHaveTextContent('not cancelled');
  });
});

describe('what a dialog keeps', () => {
  it('keeps the typed reason over a conflict', async () => {
    respond = (c) => {
      if (!c.path.endsWith('/cancel')) return undefined;
      shipment = { ...shipment, version: 4 };
      return problem(409, 'CONCURRENT_MODIFICATION');
    };
    open(`${BASE}/${ID}`);
    const dialog = await openDialog('Cancel shipment');
    await userEvent.type(screen.getByLabelText('Reason'), 'Sent by mistake');
    await userEvent.click(button('Confirm cancellation'));
    await within(dialog).findByText(/Close this dialog and check it/);
    expect(dialog).not.toHaveTextContent('Someone else');
    await userEvent.click(button('Keep shipment'));
    await openDialog('Cancel shipment');
    expect(screen.getByLabelText('Reason')).toHaveValue('Sent by mistake');
  });

  it('names the lines of the submitted version also when they changed meanwhile', async () => {
    respond = (c) => {
      if (!c.path.endsWith('/submit')) return undefined;
      shipment = { ...shipment, lines: [line(2)], version: 4 };
      return problem(422, 'PRODUCT_INACTIVE', [['lines[0].productId', 'Not active.']]);
    };
    open(`${BASE}/${ID}`);
    const dialog = await openDialog('Submit');
    await userEvent.click(button('Submit shipment'));
    await within(dialog).findByText(/Close this dialog/);
    expect(dialog).toHaveTextContent('Line 1 (MUG-1): Not active.');
  });
});

describe('many products and large numbers', () => {
  it('asks for the largest page and says when more products exist', async () => {
    respond = (c) =>
      c.path === '/api/v1/products'
        ? {
            body: {
              content: [MUG],
              page: { number: 0, size: 100, totalElements: 130, totalPages: 2 },
            },
          }
        : undefined;
    open(`${BASE}/new`);
    expect(await screen.findByText(/Listing 1 of 130 products/)).toBeInTheDocument();
    expect(calls.find((c) => c.path === '/api/v1/products')?.search.get('size')).toBe('100');
    await addProduct('MUG-1 · Coffee Mug');
    await userEvent.click(screen.getByRole('combobox', { name: 'Add product' }));
    expect(
      screen.getByText('Type to search: not all matching products are listed'),
    ).toBeInTheDocument();
    expect(screen.queryByText('No other active product matches')).not.toBeInTheDocument();
  });

  it('names the maximum also for a number beyond the safe integers', async () => {
    open(`${BASE}/${ID}/edit`);
    const input = await screen.findByLabelText('Expected quantity of MUG-1');
    await userEvent.clear(input);
    await userEvent.type(input, '99999999999999999999');
    await userEvent.click(button('Save changes'));
    expect(screen.getByText('At most 100,000')).toBeInTheDocument();
  });
});

describe('5,000 serialized units per shipment (TL-12a)', () => {
  const serialized = (n: number, expectedQuantity: number) => ({
    ...line(n),
    trackingMode: 'SERIALIZED' as const,
    expectedQuantity,
  });
  const large: Shipment = {
    ...DRAFT,
    lines: [
      { ...line(1), expectedQuantity: 9000 },
      serialized(2, 2000),
      serialized(3, 2000),
      serialized(4, 1000),
    ],
  };
  const refusal = {
    status: 422,
    body: {
      status: 422,
      code: 'VALIDATION_FAILED',
      errors: [{ field: 'lines', code: 'TOO_MANY_UNITS', message: 'Server text' }],
    },
  };

  it('accepts 5,000 and refuses 5,001 before sending, naming limit and total', async () => {
    shipment = large;
    open(`${BASE}/${ID}/edit`);
    const last = await screen.findByLabelText('Expected quantity of SKU-4');
    expect(screen.getByText(/5,000 of at most 5,000\./)).toBeInTheDocument();
    await userEvent.type(last, '{Backspace}1');
    // shown while typing, but not announced
    expect(screen.getByText(/this one has 5,001\. Split it/)).toBeInTheDocument();
    expect(screen.queryByRole('alert')).not.toBeInTheDocument();
    await userEvent.click(button('Save changes'));
    expect(screen.getByRole('alert')).toHaveTextContent(
      'at most 5,000 serialized units in total; this one has 5,001. Split it into several',
    );
    expect(sent('PUT')).toHaveLength(0);

    await userEvent.type(last, '{Backspace}0');
    await userEvent.click(button('Save changes'));
    await waitFor(() => expect(sent('PUT')).toHaveLength(1));
  }, 20000);

  it('explains the refusal of the server in the form', async () => {
    shipment = large;
    respond = (c) => (c.method === 'PUT' ? refusal : undefined);
    open(`${BASE}/${ID}/edit`);
    await userEvent.click(await screen.findByRole('button', { name: 'Save changes' }));
    const alert = await screen.findByRole('alert');
    expect(alert).toHaveTextContent('serialized units in total. Split it into several');
    expect(alert).not.toHaveTextContent('lines:');
    expect(screen.queryByText('Server text')).not.toBeInTheDocument();
  }, 20000);

  it('explains it in the submit dialog with the total', async () => {
    shipment = { ...large, lines: [...large.lines, serialized(5, 1)] };
    respond = (c) => (c.path.endsWith('/submit') ? refusal : undefined);
    open(`${BASE}/${ID}`);
    await openDialog('Submit');
    await userEvent.click(button('Submit shipment'));
    const alert = await within(screen.getByRole('dialog')).findByRole('alert');
    expect(alert).toHaveTextContent('this one has 5,001. Split it into several shipments.');
    expect(alert).not.toHaveTextContent('lines');
    expect(alert).not.toHaveTextContent('Server text');
  });
});
