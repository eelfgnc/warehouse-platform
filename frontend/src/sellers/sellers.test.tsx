import { Notifications } from '@mantine/notifications';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { fireEvent, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { useAuth } from 'react-oidc-context';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { AppRoutes } from '../routes';
import { fakeAuth } from '../test/auth';
import { renderWithProviders } from '../test/render';
import type { Seller, SellerSummary } from './types';

vi.mock('react-oidc-context', () => ({ useAuth: vi.fn(), hasAuthParams: () => false }));

const API = '/api/v1/sellers';
const ADMIN = '/admin/sellers';
const STAFF = '/warehouse/sellers';
const ID = '0198c0de-0000-7000-8000-000000000001';
const SELLER: Seller = {
  id: ID,
  applicationId: '0198c0de-0000-7000-8000-0000000000aa',
  companyName: 'Acme',
  contactName: 'Ada Lovelace',
  phone: '+905551234567',
  address: { line1: 'Street 1', city: 'Izmir', postalCode: '35000', country: 'TR' },
  taxNumber: '123',
  provisioningStatus: 'FAILED',
  createdAt: '2026-12-01T10:00:00.000Z',
  updatedAt: '2026-12-01T10:00:00.000Z',
  version: 4,
};
const SYNC = {
  attemptCount: 10,
  lastError: 'Keycloak answered 503',
  lastAttemptAt: '2026-12-02T10:00:00.000Z',
};
const SUMMARY: SellerSummary = {
  id: ID,
  companyName: 'Acme',
  contactName: 'Ada Lovelace',
  country: 'TR',
  provisioningStatus: 'FAILED',
  createdAt: '2026-12-01T10:00:00.000Z',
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

const calls: Call[] = [];
let stored: Seller;
let listed: SellerSummary[];
/** Overrides the answer of writing calls; `'lost'` is a request without an answer. */
let write: ((call: Call) => Reply | 'lost') | undefined;
/** Overrides the answer of reading calls. */
let read: ((call: Call) => Reply | undefined) | undefined;
/** Writing calls wait for this. */
let gate: Promise<void> | undefined;

beforeEach(() => {
  calls.length = 0;
  stored = { ...SELLER, ...SYNC };
  listed = [SUMMARY];
  write = undefined;
  read = undefined;
  gate = undefined;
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
    if (call.method !== 'GET') await gate;
    const reply = answer(call);
    if (reply === 'lost') throw new TypeError('Failed to fetch');
    return new Response(JSON.stringify(reply.body), {
      status: reply.status ?? 200,
      headers: { 'Content-Type': 'application/json' },
    });
  });
});

function answer(call: Call): Reply | 'lost' {
  if (call.method !== 'GET') return write ? write(call) : { body: stored };
  const override = read?.(call);
  if (override) return override;
  if (call.path === API) {
    const page = { number: 0, size: 20, totalElements: listed.length, totalPages: 1 };
    return { body: { content: listed, page } };
  }
  return call.path === `${API}/${ID}` ? { body: stored } : problem(404, 'RESOURCE_NOT_FOUND');
}

const sent = () => calls.filter((c) => c.method !== 'GET');
const listCalls = () => calls.filter((c) => c.path === API);
const click = async (name: string) => userEvent.click(await screen.findByRole('button', { name }));
const field = (name: RegExp) => screen.getByRole('textbox', { name });
const type = async (name: RegExp, value: string) => {
  await userEvent.clear(field(name));
  if (value) await userEvent.type(field(name), value);
};

function open(path: string, role = 'ADMIN') {
  vi.mocked(useAuth).mockReturnValue(fakeAuth({ roles: [role] }));
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  renderWithProviders(
    <QueryClientProvider client={client}>
      <AppRoutes />
      <Notifications />
    </QueryClientProvider>,
    [path],
  );
}

describe('seller list (UC-SELLER-007)', () => {
  it('is reached from the navigation, sorted by company name', async () => {
    open('/admin');
    const [link] = await screen.findAllByRole('link', { name: 'Sellers' });
    await userEvent.click(link as HTMLElement);
    expect(await screen.findByRole('link', { name: 'Acme' })).toHaveAttribute(
      'href',
      `${ADMIN}/${ID}`,
    );
    expect(listCalls()[0]?.search.get('sort')).toBe('companyName,asc');
    expect(screen.getByRole('cell', { name: 'Failed' })).toBeInTheDocument();
  });

  it('sends the search and every chosen status', async () => {
    open(`${ADMIN}?q=ac&provisioningStatus=FAILED&provisioningStatus=PENDING&sort=createdAt,desc`);
    await screen.findByRole('link', { name: 'Acme' });
    const search = listCalls()[0]?.search;
    expect(search?.get('q')).toBe('ac');
    expect(search?.getAll('provisioningStatus')).toEqual(['FAILED', 'PENDING']);
    expect(search?.get('sort')).toBe('createdAt,desc');
  });

  it('changes the status filter', async () => {
    open(ADMIN);
    await screen.findByRole('link', { name: 'Acme' });
    await userEvent.click(screen.getByRole('combobox', { name: 'Provisioning status' }));
    // jsdom never finishes the opening transition of the dropdown, so its options count as hidden
    const options = screen.getAllByRole('option', { hidden: true });
    await userEvent.click(options.find((o) => o.textContent === 'Synced') as HTMLElement);
    await waitFor(() =>
      expect(listCalls().at(-1)?.search.getAll('provisioningStatus')).toEqual(['SYNCED']),
    );
  });

  it('shows an empty list, and filters that match nothing can be cleared', async () => {
    listed = [];
    open(`${ADMIN}?q=zzz`);
    expect(await screen.findByText('No sellers match the filters')).toBeInTheDocument();
    await click('Clear filters');
    expect(await screen.findByText('No sellers yet')).toBeInTheDocument();
  });

  it('shows a failed load with a way to try again', async () => {
    read = () => problem(503, 'SERVICE_UNAVAILABLE');
    open(ADMIN);
    expect(await screen.findByText(/temporarily unavailable/)).toBeInTheDocument();
    read = undefined;
    await click('Try again');
    expect(await screen.findByRole('link', { name: 'Acme' })).toBeInTheDocument();
  });

  it.each(['WAREHOUSE_WORKER', 'WAREHOUSE_MANAGER'])(
    'gives %s a list under the warehouse area',
    async (role) => {
      open(STAFF, role);
      expect(await screen.findByRole('link', { name: 'Acme' })).toHaveAttribute(
        'href',
        `${STAFF}/${ID}`,
      );
    },
  );

  it('is not open to sellers', async () => {
    open(STAFF, 'SELLER');
    expect(await screen.findByRole('heading', { name: 'Access denied' })).toBeInTheDocument();
    expect(calls).toHaveLength(0);
  });
});

describe('seller detail (UC-SELLER-006, UC-SELLER-007)', () => {
  it('shows the profile and, to an admin, the sync errors', async () => {
    open(`${ADMIN}/${ID}`);
    expect(await screen.findByText('Street 1, 35000 Izmir, TR')).toBeInTheDocument();
    expect(screen.getByText('The seller account could not be set up.')).toBeInTheDocument();
    expect(screen.getByText('Keycloak answered 503')).toBeInTheDocument();
    expect(screen.getByRole('row', { name: 'Failed attempts 10' })).toBeInTheDocument();
  });

  it.each(['WAREHOUSE_WORKER', 'WAREHOUSE_MANAGER'])(
    'is read only for %s, without sync errors even if an answer carried them',
    async (role) => {
      open(`${STAFF}/${ID}`, role);
      expect(await screen.findByRole('heading', { name: 'Acme' })).toBeInTheDocument();
      expect(screen.queryByText('Keycloak answered 503')).not.toBeInTheDocument();
      expect(screen.queryByText('Latest account sync')).not.toBeInTheDocument();
      expect(screen.queryByRole('link', { name: 'Edit' })).not.toBeInTheDocument();
      expect(screen.queryByRole('button', { name: 'Retry provisioning' })).not.toBeInTheDocument();
    },
  );

  it.each([`${ADMIN}/${ID}`, `${ADMIN}/${ID}/edit`])('keeps managers out of %s', async (path) => {
    open(path, 'WAREHOUSE_MANAGER');
    expect(await screen.findByRole('heading', { name: 'Access denied' })).toBeInTheDocument();
    expect(calls).toHaveLength(0);
  });

  it('shows an unknown seller as an error', async () => {
    open(`${ADMIN}/0198c0de-0000-7000-8000-00000000ffff`);
    expect(await screen.findByText(/could not find/)).toBeInTheDocument();
  });
});

describe('retry provisioning (UC-SELLER-006)', () => {
  const retried = () => {
    stored = { ...stored, provisioningStatus: 'PENDING', attemptCount: 0, version: 5 };
    stored = { ...stored, lastError: undefined, lastAttemptAt: undefined };
    return { body: stored };
  };
  const openDialog = async () => {
    await click('Retry provisioning');
    await screen.findByRole('dialog');
  };

  it('queues the sync and shows the new state', async () => {
    write = retried;
    open(`${ADMIN}/${ID}`);
    await openDialog();
    await click('Confirm');
    expect(await screen.findByText(/It runs in the background/)).toBeInTheDocument();
    expect(await screen.findByText('The seller account is being set up.')).toBeInTheDocument();
    expect(sent()).toHaveLength(1);
    expect(sent()[0]).toMatchObject({ method: 'POST', path: `${API}/${ID}/retry-provisioning` });
    expect(sent()[0]?.key).toMatch(/^[0-9a-f-]{36}$/);
    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
  });

  it.each([
    ['PENDING', /starts now/],
    ['SYNCED', /written to the sign-in service again/],
  ] as const)('is offered while %s and says what it does', async (status, effect) => {
    stored = { ...stored, provisioningStatus: status };
    open(`${ADMIN}/${ID}`);
    await openDialog();
    expect(screen.getByText(effect)).toBeInTheDocument();
  });

  it('sends one request for a double click and keeps the dialog open meanwhile', async () => {
    let release = () => {};
    gate = new Promise((resolve) => (release = resolve));
    write = retried;
    open(`${ADMIN}/${ID}`);
    await openDialog();
    const confirm = screen.getByRole('button', { name: 'Confirm' });
    fireEvent.click(confirm);
    fireEvent.click(confirm);
    await waitFor(() => expect(screen.getByRole('button', { name: 'Cancel' })).toBeDisabled());
    await userEvent.keyboard('{Escape}');
    expect(screen.getByRole('dialog')).toBeInTheDocument();
    release();
    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
    expect(sent()).toHaveLength(1);
  });

  it('repeats an unanswered request under the same key', async () => {
    write = () => 'lost';
    open(`${ADMIN}/${ID}`);
    await openDialog();
    await click('Confirm');
    expect(
      await screen.findByText('We could not confirm that the sync was queued'),
    ).toBeInTheDocument();
    // also after the dialog was closed and opened again
    await click('Cancel');
    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
    write = retried;
    await openDialog();
    await click('Confirm');
    expect(await screen.findByText(/It runs in the background/)).toBeInTheDocument();
    expect(sent()).toHaveLength(2);
    expect(sent()[1]?.key).toBe(sent()[0]?.key);
  });

  it('uses a new key once the seller or its sync has moved on', async () => {
    // carried out, but the answer is lost
    write = () => {
      retried();
      return 'lost';
    };
    open(`${ADMIN}/${ID}`);
    await openDialog();
    await click('Confirm');
    expect(await screen.findByText('The seller account is being set up.')).toBeInTheDocument();
    write = () => ({ body: stored });
    await click('Confirm');
    await waitFor(() => expect(sent()).toHaveLength(2));
    expect(sent()[1]?.key).not.toBe(sent()[0]?.key);
  });

  it('uses a new key for a further retry after a success', async () => {
    stored = { ...stored, provisioningStatus: 'PENDING' };
    open(`${ADMIN}/${ID}`);
    for (const count of [1, 2]) {
      await openDialog();
      await click('Confirm');
      await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
      expect(sent()).toHaveLength(count);
    }
    expect(sent()[1]?.key).not.toBe(sent()[0]?.key);
  });

  it.each([
    [404, 'RESOURCE_NOT_FOUND', /could not find/],
    [403, 'ACCESS_DENIED', /do not have permission/],
  ])('shows a refusal (%i)', async (status, code, message) => {
    write = () => problem(status, code);
    open(`${ADMIN}/${ID}`);
    await openDialog();
    await click('Confirm');
    expect(await screen.findByText(message)).toBeInTheDocument();
    expect(screen.queryByText(/could not confirm/)).not.toBeInTheDocument();
  });

  it('treats a request still in progress as not confirmed', async () => {
    write = () => problem(409, 'IDEMPOTENCY_KEY_IN_PROGRESS');
    open(`${ADMIN}/${ID}`);
    await openDialog();
    await click('Confirm');
    expect(await screen.findByText(/still being processed/)).toBeInTheDocument();
    expect(screen.getByText('We could not confirm that the sync was queued')).toBeInTheDocument();
  });
});

describe('seller edit (UC-SELLER-009)', () => {
  const EDIT = `${ADMIN}/${ID}/edit`;
  const save = () => click('Save changes');
  const loaded = () => screen.findByRole('textbox', { name: /Company name/ });

  it('sends all editable fields with the version and leaves cleared ones out', async () => {
    write = () => {
      stored = { ...stored, companyName: 'Acme Two', taxNumber: undefined, version: 5 };
      return { body: stored };
    };
    open(`${ADMIN}/${ID}`);
    await userEvent.click(await screen.findByRole('link', { name: 'Edit' }));
    await loaded();
    await type(/Company name/, ' Acme Two ');
    await type(/Phone/, '+90 555 000 (11) 22');
    await type(/Tax number/, '');
    await save();
    expect(await screen.findByText('Acme Two was saved.')).toBeInTheDocument();
    expect(await screen.findByRole('heading', { name: 'Acme Two' })).toBeInTheDocument();
    expect(sent()).toHaveLength(1);
    expect(sent()[0]).toMatchObject({ method: 'PUT', path: `${API}/${ID}` });
    expect(sent()[0]?.body).toStrictEqual({
      companyName: 'Acme Two',
      contactName: 'Ada Lovelace',
      phone: '+905550001122',
      address: { line1: 'Street 1', city: 'Izmir', postalCode: '35000', country: 'TR' },
      version: 4,
    });
  });

  it('does not send invalid input', async () => {
    open(EDIT);
    await loaded();
    await type(/Company name/, '');
    await type(/Phone/, '0555');
    await save();
    expect(screen.getByText('Enter the company name')).toBeInTheDocument();
    expect(screen.getByText(/country code/)).toBeInTheDocument();
    expect(sent()).toHaveLength(0);
  });

  it('shows the errors of the server at their fields', async () => {
    write = () =>
      problem(422, 'VALIDATION_FAILED', [
        { field: 'companyName', message: 'must not be blank' },
        { field: 'address.city', message: 'too long' },
      ]);
    open(EDIT);
    await loaded();
    await save();
    expect(await screen.findByText('must not be blank')).toBeInTheDocument();
    expect(screen.getByText('too long')).toBeInTheDocument();
  });

  it('offers a reload after a version conflict and saves with the new version', async () => {
    write = () => {
      stored = { ...stored, contactName: 'Grace Hopper', version: 9 };
      return problem(409, 'CONCURRENT_MODIFICATION');
    };
    open(EDIT);
    await loaded();
    await type(/Company name/, 'Typed');
    await save();
    expect(await screen.findByText(/changed in the meantime/)).toBeInTheDocument();
    // the typed text stays until the admin gives it up
    expect(field(/Company name/)).toHaveValue('Typed');
    await click('Discard my changes and reload');
    await waitFor(() => expect(field(/Contact person/)).toHaveValue('Grace Hopper'));
    expect(field(/Company name/)).toHaveValue('Acme');
    write = undefined;
    await save();
    await waitFor(() => expect(sent()).toHaveLength(2));
    expect(sent()[1]?.body).toMatchObject({ version: 9 });
  });

  it('keeps the typed text when the reload fails', async () => {
    write = () => problem(409, 'CONCURRENT_MODIFICATION');
    open(EDIT);
    await loaded();
    await type(/Company name/, 'Typed');
    await save();
    read = () => problem(503, 'SERVICE_UNAVAILABLE');
    await click('Discard my changes and reload');
    expect(await screen.findByText(/could not be loaded/)).toBeInTheDocument();
    expect(field(/Company name/)).toHaveValue('Typed');
  });

  it('does not claim that nothing was saved when no answer arrived', async () => {
    write = () => 'lost';
    open(EDIT);
    await loaded();
    await save();
    expect(
      await screen.findByText('We could not confirm that the seller was saved'),
    ).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Discard my changes and reload' })).toBeEnabled();
  });

  it('does not bring the admin back when the answer arrives after they left', async () => {
    let release = () => {};
    gate = new Promise((resolve) => (release = resolve));
    open(EDIT);
    await loaded();
    await save();
    await userEvent.click(screen.getByRole('link', { name: 'Cancel' }));
    await userEvent.click(await screen.findByRole('link', { name: 'Back to sellers' }));
    release();
    expect(await screen.findByText('Acme was saved.')).toBeInTheDocument();
    expect(screen.getByRole('heading', { name: 'Sellers' })).toBeInTheDocument();
  });

  it('shows a failed load', async () => {
    read = () => problem(404, 'RESOURCE_NOT_FOUND');
    open(EDIT);
    expect(await screen.findByText(/could not find/)).toBeInTheDocument();
  });
});
