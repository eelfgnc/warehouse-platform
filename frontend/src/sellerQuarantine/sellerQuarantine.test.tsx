import { MantineProvider } from '@mantine/core';
import { Notifications } from '@mantine/notifications';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { act, render, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { useAuth } from 'react-oidc-context';
import { createMemoryRouter, RouterProvider } from 'react-router-dom';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { AppRoutes } from '../routes';
import { fakeAuth } from '../test/auth';
import { theme } from '../theme';
import type { Lot, LotDetail } from './types';

vi.mock('react-oidc-context', () => ({ useAuth: vi.fn(), hasAuthParams: () => false }));
// the viewer has its own tests
vi.mock('../attachments/AttachmentGallery', () => ({
  AttachmentGallery: ({ ids }: { ids: string[] }) => <div>Gallery: {ids.join(',')}</div>,
}));

const ID = '0198c0de-0000-7000-8000-000000000501';
const PRODUCT = '0198c0de-0000-7000-8000-000000000601';
const LIST = '/seller/quarantine';
const DETAIL = `${LIST}/${ID}`;

const LOT: LotDetail = {
  lotId: ID,
  lotNumber: 'QL-000007',
  productId: PRODUCT,
  sku: 'MUG-1',
  trackingMode: 'QUANTITY',
  quantity: 5,
  status: 'AWAITING_DECISION',
  sourceType: 'INSPECTION',
  sourceShipmentNumber: 'IN-000101',
  createdAt: '2026-12-20T10:00:00.000Z',
  version: 2,
  reasons: [{ reasonCode: 'DEFECTIVE', quantity: 5, note: 'Handle is loose' }],
  attachmentIds: ['a-1'],
  units: [],
};

const PROFILE = {
  id: 's-1',
  companyName: 'Acme Trading',
  contactName: 'Jane Doe',
  phone: '+905551234567',
  address: { line1: '1 Market Street', city: 'Ankara', postalCode: '06000', country: 'TR' },
  createdAt: '2026-12-01T10:00:00.000Z',
  updatedAt: '2026-12-01T10:00:00.000Z',
  version: 1,
};

type Reply = { status?: number; body?: unknown } | Error;
interface Call {
  method: string;
  path: string;
  search: URLSearchParams;
  key: string | null;
  body: Record<string, unknown> | undefined;
}

let calls: Call[];
let stored: LotDetail;
let respond: (call: Call) => Reply | Promise<Reply> | undefined;

const problem = (status: number, code: string, errors?: [string, string][]): Reply => ({
  status,
  body: {
    status,
    code,
    title: code,
    correlationId: 'c-1',
    errors: errors?.map(([field, message]) => ({ field, message })),
  },
});
const posts = () => calls.filter((c) => c.method === 'POST');
const listCalls = () => calls.filter((c) => c.path === '/api/v1/quarantine-lots');
const page = (content: Lot[]) => ({
  content,
  page: { number: 0, size: 20, totalElements: content.length, totalPages: 1 },
});

function answer(call: Call): Reply {
  if (call.path === '/api/v1/sellers/me') return { body: PROFILE };
  if (call.path === '/api/v1/seller-applications/me') {
    return { body: { id: 'sa-1', applicantEmail: 'jane@example.com' } };
  }
  if (call.path === `/api/v1/products/${PRODUCT}`) {
    return { body: { id: PRODUCT, sku: 'MUG-1', name: 'Coffee Mug' } };
  }
  if (call.path === '/api/v1/quarantine-lots') return { body: page([stored]) };
  if (call.path === `/api/v1/quarantine-lots/${ID}/decide`) {
    const { decision, returnRecipient } = call.body as Pick<
      LotDetail,
      'decision' | 'returnRecipient'
    >;
    stored = {
      ...stored,
      decision,
      returnRecipient,
      decidedAt: '2026-12-25T10:00:00.000Z',
      status: decision === 'DISPOSE' ? 'DISPOSAL_REQUESTED' : 'RETURN_REQUESTED',
      version: stored.version + 1,
    };
    return { body: stored };
  }
  if (call.path === `/api/v1/quarantine-lots/${ID}`) return { body: stored };
  return problem(404, 'RESOURCE_NOT_FOUND') as Reply;
}

beforeEach(() => {
  calls = [];
  stored = LOT;
  respond = () => undefined;
  vi.mocked(useAuth).mockReturnValue(fakeAuth({ roles: ['SELLER'] }));
  vi.stubGlobal('fetch', async (request: Request) => {
    const text = await request.text();
    const url = new URL(request.url);
    const call: Call = {
      method: request.method,
      path: url.pathname,
      search: url.searchParams,
      key: request.headers.get('Idempotency-Key'),
      body: text ? (JSON.parse(text) as Record<string, unknown>) : undefined,
    };
    calls.push(call);
    const reply = (await respond(call)) ?? answer(call);
    if (reply instanceof Error) throw reply;
    return new Response(JSON.stringify(reply.body), {
      status: reply.status ?? 200,
      headers: {
        'Content-Type': reply.status ? 'application/problem+json' : 'application/json',
      },
    });
  });
});

function show(path: string) {
  const router = createMemoryRouter([{ path: '*', element: <AppRoutes /> }], {
    initialEntries: [path],
  });
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  render(
    <MantineProvider theme={theme}>
      <Notifications />
      <QueryClientProvider client={client}>
        <RouterProvider router={router} />
      </QueryClientProvider>
    </MantineProvider>,
  );
  return { router, user: userEvent.setup({ delay: null }) };
}

type User = ReturnType<typeof userEvent.setup>;

async function openDialog(user: User) {
  await user.click(await screen.findByRole('button', { name: 'Decide what happens' }));
  return screen.findByRole('dialog', { name: 'Decide on QL-000007' });
}

const field = (dialog: HTMLElement, name: RegExp) => within(dialog).getByRole('textbox', { name });

async function chooseReturn(user: User) {
  const dialog = await openDialog(user);
  await user.click(within(dialog).getByRole('radio', { name: /Return the goods/ }));
  await waitFor(() => expect(field(dialog, /^E-mail/)).toHaveValue('jane@example.com'));
  await waitFor(() => expect(field(dialog, /^Name/)).toHaveValue('Jane Doe'));
  return dialog;
}

const submitReturn = (user: User, dialog: HTMLElement) =>
  user.click(within(dialog).getByRole('button', { name: 'Return 5 units' }));

describe('seller quarantine list', () => {
  it('shows the lots that await a decision first, with a link to each', async () => {
    const { user, router } = show(LIST);
    const link = await screen.findByRole('link', { name: 'QL-000007' });
    expect(listCalls()[0]?.search.getAll('status')).toEqual(['AWAITING_DECISION']);
    expect(listCalls()[0]?.search.get('sort')).toBe('createdAt,desc');
    expect(screen.getByText('Inspection of IN-000101')).toBeInTheDocument();
    await user.click(link);
    expect(await screen.findByRole('heading', { name: 'Lot QL-000007' })).toBeInTheDocument();
    expect(router.state.location.pathname).toBe(DETAIL);
    expect(screen.getByRole('link', { name: 'Quarantine' })).toBeInTheDocument();
  });

  it('says that nothing waits and offers all lots', async () => {
    respond = (c) => (c.search.has('status') ? { body: page([]) } : undefined);
    const { user } = show(LIST);
    expect(await screen.findByText('No lots are waiting for your decision')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Show all lots' }));
    expect(await screen.findByRole('link', { name: 'QL-000007' })).toBeInTheDocument();
    expect(listCalls().at(-1)?.search.has('status')).toBe(false);
  });

  it('filters by the product of the address', async () => {
    const { user } = show(`${LIST}?status=ALL&productId=${PRODUCT}`);
    expect(await screen.findByText('Product: MUG-1 - Coffee Mug')).toBeInTheDocument();
    expect(listCalls()[0]?.search.get('productId')).toBe(PRODUCT);
    await user.click(screen.getByRole('button', { name: 'Show all products' }));
    await waitFor(() => expect(listCalls().at(-1)?.search.has('productId')).toBe(false));
  });

  it('shows a failed load with a way to try again', async () => {
    let fail = true;
    respond = (c) =>
      c.path === '/api/v1/quarantine-lots' && fail ? problem(500, 'INTERNAL_ERROR') : undefined;
    const { user } = show(LIST);
    await screen.findByText(/Something went wrong on our side/);
    fail = false;
    await user.click(screen.getByRole('button', { name: /try again|retry/i }));
    expect(await screen.findByRole('link', { name: 'QL-000007' })).toBeInTheDocument();
  });
});

describe('seller quarantine lot', () => {
  it('shows what is needed to decide: reasons, notes and photos', async () => {
    show(DETAIL);
    expect(await screen.findByText('Handle is loose')).toBeInTheDocument();
    expect(screen.getByText('Defective')).toBeInTheDocument();
    expect(screen.getByText('Gallery: a-1')).toBeInTheDocument();
    expect(screen.getByText('Inspection of IN-000101')).toBeInTheDocument();
    expect(screen.getByText(/You have not decided yet/)).toBeInTheDocument();
    expect(screen.queryByText(/warehouse code|location/i)).not.toBeInTheDocument();
  });

  it('shows the units of a serialized lot', async () => {
    stored = {
      ...LOT,
      sourceType: 'ADJUSTMENT',
      sourceShipmentNumber: undefined,
      trackingMode: 'SERIALIZED',
      attachmentIds: [],
      units: [{ unitId: 'u-1', barcode: 'IU-000001', status: 'QUARANTINED' }],
    };
    show(DETAIL);
    const units = await screen.findByRole('table', { name: 'Units' });
    expect(within(units).getByText('IU-000001')).toBeInTheDocument();
    expect(within(units).getByText('In quarantine')).toBeInTheDocument();
    expect(screen.getByText('Stock adjustment')).toBeInTheDocument();
    expect(screen.getByText('This lot has no photos.')).toBeInTheDocument();
  });

  it('shows a decided lot read-only with what happened since', async () => {
    stored = {
      ...LOT,
      status: 'RETURNED',
      decision: 'RETURN_TO_SELLER',
      decidedAt: '2026-12-21T10:00:00.000Z',
      returnRecipient: {
        name: 'Jane Doe',
        phone: '+905551234567',
        email: 'jane@example.com',
        address: PROFILE.address,
      },
      returnedAt: '2026-12-23T10:00:00.000Z',
      returnCarrier: 'DHL',
      returnTrackingNumber: 'TRACK-1',
    };
    show(DETAIL);
    const facts = await screen.findByRole('table', { name: 'Decision' });
    for (const text of ['Return the goods', 'DHL', 'TRACK-1', 'jane@example.com']) {
      expect(within(facts).getByText(text)).toBeInTheDocument();
    }
    expect(within(facts).getByText('Shipped to you')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Decide what happens' })).not.toBeInTheDocument();
  });

  it('shows when a lot was disposed of', async () => {
    stored = {
      ...LOT,
      status: 'DISPOSED',
      decision: 'DISPOSE',
      disposedAt: '2026-12-23T10:00:00.000Z',
    };
    show(DETAIL);
    const facts = await screen.findByRole('table', { name: 'Decision' });
    expect(within(facts).getByText('Disposed of', { selector: 'th' })).toBeInTheDocument();
  });

  it('answers an unknown lot with a way back', async () => {
    respond = (c) =>
      c.path.startsWith('/api/v1/quarantine-lots') ? problem(404, 'RESOURCE_NOT_FOUND') : undefined;
    show(DETAIL);
    expect(await screen.findByText(/could not find/)).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Back to quarantine' })).toBeInTheDocument();
  });
});

describe('deciding', () => {
  it('asks for a choice, then disposes of the whole lot', async () => {
    const { user } = show(DETAIL);
    const dialog = await openDialog(user);
    expect(within(dialog).getByText(/whole lot: 5 units of MUG-1/)).toBeInTheDocument();
    expect(within(dialog).getByText(/This decision is final/)).toBeInTheDocument();
    await user.click(within(dialog).getByRole('button', { name: 'Confirm decision' }));
    expect(within(dialog).getByText('Choose what happens to the goods')).toBeInTheDocument();
    expect(posts()).toHaveLength(0);

    await user.click(within(dialog).getByRole('radio', { name: /Dispose of the goods/ }));
    await user.click(within(dialog).getByRole('button', { name: 'Dispose of 5 units' }));
    expect(await screen.findByText('Your decision for QL-000007 was recorded.')).toBeVisible();
    expect(posts()[0]?.body).toEqual({ version: 2, decision: 'DISPOSE' });
    expect(posts()[0]?.key).toBeTruthy();
    expect(await screen.findByRole('table', { name: 'Decision' })).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Decide what happens' })).not.toBeInTheDocument();
  });

  it('prefills the recipient from the profile, keeps it editable and sends it', async () => {
    const { user } = show(DETAIL);
    const dialog = await chooseReturn(user);
    expect(field(dialog, /^Phone/)).toHaveValue('+905551234567');
    expect(field(dialog, /^Street/)).toHaveValue('1 Market Street');
    expect(field(dialog, /^City/)).toHaveValue('Ankara');
    await user.clear(field(dialog, /^Name/));
    await user.type(field(dialog, /^Name/), 'John Roe');
    await submitReturn(user, dialog);
    await waitFor(() => expect(posts()).toHaveLength(1));
    expect(posts()[0]?.body).toEqual({
      version: 2,
      decision: 'RETURN_TO_SELLER',
      returnRecipient: {
        name: 'John Roe',
        phone: '+905551234567',
        email: 'jane@example.com',
        address: { line1: '1 Market Street', city: 'Ankara', postalCode: '06000', country: 'TR' },
      },
    });
  });

  it('works without the profile and requires the whole recipient', async () => {
    respond = (c) =>
      c.path === '/api/v1/sellers/me' || c.path === '/api/v1/seller-applications/me'
        ? problem(503, 'SERVICE_UNAVAILABLE')
        : undefined;
    const { user } = show(DETAIL);
    const dialog = await openDialog(user);
    await user.click(within(dialog).getByRole('radio', { name: /Return the goods/ }));
    expect(await within(dialog).findByText(/You can enter the details yourself/)).toBeVisible();
    await submitReturn(user, dialog);
    for (const message of ['Enter the name', 'Enter the street', 'Enter the postal code']) {
      expect(within(dialog).getByText(message)).toBeInTheDocument();
    }
    expect(within(dialog).getByText('Enter a valid e-mail address')).toBeInTheDocument();
    expect(posts()).toHaveLength(0);

    respond = () => undefined;
    await user.click(within(dialog).getByRole('button', { name: 'Load my details again' }));
    await waitFor(() => expect(field(dialog, /^Name/)).toHaveValue('Jane Doe'));
  });

  it('puts the errors of the server on their fields', async () => {
    respond = (c) =>
      c.method === 'POST'
        ? problem(422, 'RETURN_RECIPIENT_REQUIRED', [
            ['returnRecipient.phone', 'is required'],
            ['returnRecipient.address.city', 'city is required'],
          ])
        : undefined;
    const { user } = show(DETAIL);
    const dialog = await chooseReturn(user);
    await submitReturn(user, dialog);
    expect(await within(dialog).findByText('is required')).toBeInTheDocument();
    expect(within(dialog).getByText('city is required')).toBeInTheDocument();
    expect(field(dialog, /^City/)).toHaveAttribute('aria-invalid', 'true');
    expect(within(dialog).getByText('Enter the complete recipient for the return.')).toBeVisible();
    expect(within(dialog).getByText('Your decision was not recorded')).toBeInTheDocument();
  });

  it('sends a lost answer again with the same key', async () => {
    let lost = true;
    respond = (c) => {
      if (c.method !== 'POST' || !lost) return undefined;
      lost = false;
      return new TypeError('network down');
    };
    const { user } = show(DETAIL);
    const dialog = await openDialog(user);
    await user.click(within(dialog).getByRole('radio', { name: /Dispose of the goods/ }));
    const confirm = within(dialog).getByRole('button', { name: 'Dispose of 5 units' });
    await user.click(confirm);
    expect(
      await within(dialog).findByText('We could not confirm that your decision was recorded'),
    ).toBeInTheDocument();
    await waitFor(() => expect(confirm).toBeEnabled());
    await user.click(confirm);
    await waitFor(() => expect(posts()).toHaveLength(2));
    expect(posts()[1]?.key).toBe(posts()[0]?.key);
  });

  it('shows what is recorded when it was decided in another tab', async () => {
    respond = (c) => {
      if (c.method !== 'POST') return undefined;
      stored = { ...LOT, status: 'DISPOSAL_REQUESTED', decision: 'DISPOSE', version: 3 };
      return problem(409, 'QUARANTINE_DECISION_ALREADY_MADE');
    };
    const { user } = show(DETAIL);
    const dialog = await chooseReturn(user);
    await submitReturn(user, dialog);
    expect(
      await within(dialog).findByText('A decision is already recorded for this lot'),
    ).toBeInTheDocument();
    expect(within(dialog).getByText('Decision: Dispose of the goods.')).toBeInTheDocument();
    expect(
      within(dialog).queryByRole('button', { name: /Return 5 units/ }),
    ).not.toBeInTheDocument();
  });

  it('keeps the entries after a change of the lot and asks to check it', async () => {
    respond = (c) => {
      if (c.method !== 'POST') return undefined;
      stored = { ...LOT, version: 3 };
      return problem(409, 'CONCURRENT_MODIFICATION');
    };
    const { user } = show(DETAIL);
    const dialog = await chooseReturn(user);
    await submitReturn(user, dialog);
    expect(await within(dialog).findByText(/Close this dialog and check it/)).toBeInTheDocument();
    expect(within(dialog).getByText(/Everything you entered is kept/)).toBeInTheDocument();
    await user.click(within(dialog).getByRole('button', { name: 'Cancel' }));
    respond = () => undefined;
    const again = await openDialog(user);
    expect(field(again, /^Name/)).toHaveValue('Jane Doe');
    await submitReturn(user, again);
    await waitFor(() => expect(posts()).toHaveLength(2));
    expect(posts()[1]?.body?.version).toBe(3);
    expect(posts()[1]?.key).not.toBe(posts()[0]?.key);
  });

  it('asks before typed entries are lost, but not for the prefill alone', async () => {
    const { user, router } = show(DETAIL);
    let dialog = await chooseReturn(user);
    await user.click(within(dialog).getByRole('button', { name: 'Cancel' }));
    await act(() => router.navigate(LIST));
    expect(router.state.location.pathname).toBe(LIST);

    await act(() => router.navigate(DETAIL));
    dialog = await openDialog(user);
    await user.click(within(dialog).getByRole('radio', { name: /Return the goods/ }));
    await waitFor(() => expect(field(dialog, /^Name/)).toHaveValue('Jane Doe'));
    await user.type(field(dialog, /^Name/), ' Jr');
    await user.click(within(dialog).getByRole('button', { name: 'Cancel' }));
    await act(() => router.navigate(LIST));
    const question = await screen.findByRole('dialog', { name: 'Discard your changes?' });
    expect(router.state.location.pathname).toBe(DETAIL);
    await user.click(within(question).getByRole('button', { name: 'Discard changes' }));
    await waitFor(() => expect(router.state.location.pathname).toBe(LIST));
  });
});
