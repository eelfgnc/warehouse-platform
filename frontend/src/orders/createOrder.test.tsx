import { MantineProvider } from '@mantine/core';
import { Notifications, notifications } from '@mantine/notifications';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { render, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { useAuth } from 'react-oidc-context';
import { createMemoryRouter, RouterProvider } from 'react-router-dom';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { AppRoutes } from '../routes';
import { fakeAuth } from '../test/auth';
import { theme } from '../theme';
import type { CreateOrderInput, Order } from './types';

vi.mock('react-oidc-context', () => ({ useAuth: vi.fn(), hasAuthParams: () => false }));

const ID = '0198c0de-0000-7000-8000-000000000301';
const API = '/api/v1/fulfillment-orders';
const BASE = '/seller/orders';

const product = (id: string, sku: string, name: string) => ({
  id,
  sku,
  name,
  trackingMode: 'QUANTITY',
  active: true,
});
const PRODUCTS = [product('p-1', 'MUG-1', 'Coffee Mug'), product('p-2', 'CAM-1', 'Camera')];

interface Call {
  method: string;
  path: string;
  headers: Headers;
  body: CreateOrderInput | undefined;
}
type Reply = { status?: number; body?: unknown } | Error | Promise<{ status?: number }>;

const calls: Call[] = [];
/** Overrides the answer to the next POSTs; undefined creates the order. */
let respond: () => Reply | undefined;
let created: Order | undefined;

const posts = () => calls.filter((c) => c.method === 'POST');
const keys = () => posts().map((c) => c.headers.get('Idempotency-Key'));

const problem = (status: number, code: string, errors?: [string, string, string][]) => ({
  status,
  body: {
    status,
    code,
    title: code,
    correlationId: 'c-1',
    errors: errors?.map(([field, errorCode, message]) => ({ field, code: errorCode, message })),
  },
});

const page = (content: unknown[]) => ({
  content,
  page: { number: 0, size: 100, totalElements: content.length, totalPages: 1 },
});

function store(input: CreateOrderInput): Order {
  return {
    id: ID,
    orderNumber: 'FO-00000301',
    type: 'STANDARD',
    status: 'AWAITING_RESERVATION',
    recipient: input.recipient,
    lines: input.lines.map((line, i) => ({
      lineId: `l-${i}`,
      productId: line.productId,
      sku: PRODUCTS.find((p) => p.id === line.productId)?.sku ?? '?',
      productName: 'Coffee Mug',
      trackingMode: 'QUANTITY',
      quantity: line.quantity,
    })),
    packingAttachmentIds: [],
    createdAt: '2026-12-01T10:00:00.000Z',
    updatedAt: '2026-12-01T10:00:00.000Z',
    version: 0,
  };
}

beforeEach(() => {
  calls.length = 0;
  respond = () => undefined;
  created = undefined;
  notifications.clean();
  vi.stubGlobal('fetch', async (request: Request) => {
    const url = new URL(request.url);
    const text = await request.text();
    const call: Call = {
      method: request.method,
      path: url.pathname,
      headers: request.headers,
      body: text ? (JSON.parse(text) as CreateOrderInput) : undefined,
    };
    calls.push(call);
    let reply: Reply;
    if (call.method === 'POST') {
      const override = respond();
      if (override) reply = await override;
      else {
        created = store(call.body as CreateOrderInput);
        reply = { status: 201, body: created };
      }
    } else if (call.path === '/api/v1/products') {
      reply = { body: page(PRODUCTS) };
    } else {
      reply = { body: call.path === API ? page([]) : created };
    }
    if (reply instanceof Error) throw reply;
    return new Response(JSON.stringify('body' in reply ? reply.body : {}), {
      status: reply.status ?? 200,
      headers: { 'Content-Type': 'application/json' },
    });
  });
});

function open(path = `${BASE}/new`) {
  vi.mocked(useAuth).mockReturnValue(fakeAuth({ roles: ['SELLER'] }));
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
  return { user: userEvent.setup(), router };
}

type User = ReturnType<typeof userEvent.setup>;

const field = (name: RegExp) => screen.getByRole('textbox', { name });
const submit = (user: User) => user.click(screen.getByRole('button', { name: 'Create order' }));

/**
 * Fills a field in one step. `user.type` renders the form once per character, and the form holds the
 * whole country list, so typing took most of the time of these tests.
 */
async function enter(user: User, element: HTMLElement, text: string) {
  await user.click(element);
  await user.paste(text);
}

async function openForm() {
  const result = open();
  await screen.findByRole('heading', { name: 'New order' });
  return result;
}

async function addProduct(user: User, sku: string, quantity: string) {
  await user.click(screen.getByRole('combobox', { name: 'Add product' }));
  await user.click(await screen.findByRole('option', { name: new RegExp(sku) }));
  await enter(user, screen.getByRole('textbox', { name: `Quantity of ${sku}` }), quantity);
}

async function fillRecipient(user: User) {
  await enter(user, field(/^Name/), 'Test Buyer');
  await enter(user, field(/^Phone/), '+1 (555) 123-4567');
  await enter(user, field(/^E-mail/), 'buyer@example.test');
  await enter(user, field(/^Street and number/), '5 Elm Street');
  await enter(user, field(/^City/), 'Springfield');
  await user.click(screen.getByRole('combobox', { name: /^Country/ }));
  await user.click(await screen.findByRole('option', { name: 'United States' }));
}

async function filled() {
  const result = await openForm();
  await fillRecipient(result.user);
  await addProduct(result.user, 'MUG-1', '2');
  return result;
}

describe('create an order', () => {
  it('is reached from the order list', async () => {
    const { user } = open(BASE);
    await user.click(await screen.findByRole('link', { name: 'New order' }));
    expect(await screen.findByRole('heading', { name: 'New order' })).toBeInTheDocument();
  });

  it('sends the order with a key and opens it', async () => {
    const { user, router } = await filled();
    await enter(user, field(/^External reference/), ' ETSY-9 ');
    await submit(user);

    expect(await screen.findByRole('heading', { name: 'FO-00000301' })).toBeInTheDocument();
    expect(router.state.location.pathname).toBe(`${BASE}/${ID}`);
    expect(screen.getByText(/stock for this order is being reserved/)).toBeInTheDocument();
    expect(await screen.findByText('Order FO-00000301 was created.')).toBeInTheDocument();
    expect(posts()).toHaveLength(1);
    expect(posts()[0]?.path).toBe(API);
    expect(keys()[0]).toMatch(/^[0-9a-f-]{36}$/);
    expect(posts()[0]?.body).toEqual({
      externalOrderReference: 'ETSY-9',
      recipient: {
        name: 'Test Buyer',
        phone: '+15551234567',
        email: 'buyer@example.test',
        address: { line1: '5 Elm Street', city: 'Springfield', country: 'US' },
      },
      lines: [{ productId: 'p-1', quantity: 2 }],
    });
  });

  it('asks for the required values and sends nothing', async () => {
    const { user } = await openForm();
    await submit(user);

    for (const message of [
      'Enter the name',
      /Enter the number with \+/,
      'Enter a valid e-mail address',
      'Enter the street',
      'Enter the city',
      'Select a country',
      'Add a product',
    ]) {
      expect(screen.getByText(message)).toBeInTheDocument();
    }
    expect(posts()).toHaveLength(0);
  });

  it('checks the quantity, and a removed line is not ordered', async () => {
    const { user } = await filled();
    await addProduct(user, 'CAM-1', '100001');
    await submit(user);
    expect(screen.getByText('At most 100,000')).toBeInTheDocument();

    await user.clear(screen.getByRole('textbox', { name: 'Quantity of CAM-1' }));
    await submit(user);
    expect(screen.getByText('Enter a whole number of at least 1')).toBeInTheDocument();
    expect(posts()).toHaveLength(0);

    await user.click(screen.getByRole('button', { name: 'Remove CAM-1' }));
    await submit(user);
    await screen.findByRole('heading', { name: 'FO-00000301' });
    expect(posts()[0]?.body?.lines).toEqual([{ productId: 'p-1', quantity: 2 }]);
  });

  it('lists the shortages per product and may be sent again with the same key', async () => {
    respond = () =>
      problem(422, 'INSUFFICIENT_STOCK', [
        ['lines[0].quantity', 'INSUFFICIENT_STOCK', 'requested 2, available in total 1'],
        ['lines[1].quantity', 'PRODUCT_INACTIVE', 'requested 3, available in total 0'],
      ]);
    const { user } = await filled();
    await addProduct(user, 'CAM-1', '3');
    await submit(user);

    const alert = await screen.findByRole('alert');
    expect(alert).toHaveTextContent('The order was not created');
    expect(
      within(alert)
        .getAllByRole('listitem')
        .map((item) => item.textContent),
    ).toEqual([
      'MUG-1: Not enough stock (requested 2, available in total 1)',
      'CAM-1: Product is no longer active (requested 3, available in total 0)',
    ]);
    expect(screen.getByRole('textbox', { name: 'Quantity of MUG-1' })).toHaveAccessibleDescription(
      'Not enough stock',
    );

    respond = () => undefined;
    await submit(user);
    await screen.findByRole('heading', { name: 'FO-00000301' });
    expect(keys()[1]).toBe(keys()[0]);
  });

  it('says when the items cannot be shipped together', async () => {
    respond = () =>
      problem(422, 'INSUFFICIENT_STOCK', [
        ['lines[0].quantity', 'NOT_IN_SINGLE_WAREHOUSE', 'requested 2, available in total 6'],
      ]);
    const { user } = await filled();
    await submit(user);

    const alert = await screen.findByRole('alert');
    expect(alert).toHaveTextContent('These items cannot be shipped together.');
    expect(alert).toHaveTextContent(
      'MUG-1: Cannot be shipped together (requested 2, available in total 6)',
    );
  });

  it('puts field errors of the server on their fields', async () => {
    respond = () =>
      problem(422, 'VALIDATION_FAILED', [
        ['recipient.email', 'INVALID', 'must be a well-formed email address'],
        ['recipient.address.country', 'INVALID', 'unknown country'],
      ]);
    const { user } = await filled();
    await submit(user);

    expect(await screen.findByText('must be a well-formed email address')).toBeInTheDocument();
    expect(screen.getByText('unknown country')).toBeInTheDocument();
    expect(screen.queryByRole('alert')).not.toBeInTheDocument();
  });

  it('marks the line of a product that cannot be ordered', async () => {
    respond = () =>
      problem(422, 'PRODUCT_INACTIVE', [
        ['lines[0].productId', 'PRODUCT_INACTIVE', 'The product is not active.'],
      ]);
    const { user } = await filled();
    await submit(user);

    expect(await screen.findByRole('alert')).toHaveTextContent(
      'A selected product is no longer active.',
    );
    expect(screen.getByRole('table', { name: 'Products' })).toHaveTextContent(
      'The product is not active.',
    );
  });

  it.each([
    ['a lost answer', () => new TypeError('Failed to fetch'), /could not reach the server/],
    ['an unavailable service', () => problem(503, 'SERVICE_UNAVAILABLE'), /temporarily/],
    ['a running first attempt', () => problem(409, 'IDEMPOTENCY_KEY_IN_PROGRESS'), /still being/],
  ])('keeps the key after %s, and takes a new one for changed content', async (_, reply, text) => {
    respond = reply;
    const { user } = await filled();
    await submit(user);

    const alert = await screen.findByRole('alert');
    expect(alert).toHaveTextContent('We could not confirm that the order was created');
    expect(alert).toHaveTextContent(text);
    expect(within(alert).getByRole('link', { name: 'check your orders' })).toHaveAttribute(
      'target',
      '_blank',
    );

    await submit(user);
    await waitFor(() => expect(posts()).toHaveLength(2));
    expect(keys()[1]).toBe(keys()[0]);

    await screen.findByRole('alert');
    await enter(user, field(/^Sales channel/), 'Etsy');
    await submit(user);
    await waitFor(() => expect(posts()).toHaveLength(3));
    expect(keys()[2]).not.toBe(keys()[0]);
  });

  it('asks before typed input is lost', async () => {
    const { user, router } = await openForm();
    await enter(user, field(/^Name/), 'Test Buyer');
    await user.click(screen.getByRole('link', { name: 'Cancel' }));

    const dialog = await screen.findByRole('dialog');
    expect(dialog).toHaveTextContent('Your changes on this order are not saved.');
    await user.click(within(dialog).getByRole('button', { name: 'Keep editing' }));
    expect(router.state.location.pathname).toBe(`${BASE}/new`);
  });

  it('leaves an untouched form without asking', async () => {
    const { user, router } = await openForm();
    await user.click(screen.getByRole('link', { name: 'Cancel' }));
    await waitFor(() => expect(router.state.location.pathname).toBe(BASE));
  });

  it('creates one order only, and stays away when the seller left while saving', async () => {
    let answer: (reply: { status: number }) => void = () => {};
    respond = () => new Promise((resolve) => (answer = resolve));
    const { user, router } = await filled();
    await submit(user);
    await submit(user);
    expect(posts()).toHaveLength(1);
    expect(field(/^Name/)).toBeDisabled();

    await user.click(screen.getByRole('link', { name: 'Cancel' }));
    await user.click(await screen.findByRole('button', { name: 'Discard changes' }));
    await waitFor(() => expect(router.state.location.pathname).toBe(BASE));
    answer({ status: 201 });
    await new Promise((resolve) => setTimeout(resolve, 20));
    expect(router.state.location.pathname).toBe(BASE);
  });
});
