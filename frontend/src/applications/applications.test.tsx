import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { useAuth } from 'react-oidc-context';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { AppRoutes } from '../routes';
import { fakeAuth } from '../test/auth';
import { renderWithProviders } from '../test/render';
import type { Application } from './types';

vi.mock('react-oidc-context', () => ({ useAuth: vi.fn(), hasAuthParams: () => false }));

const ACME: Application = {
  id: '0198c0de-0000-7000-8000-000000000001',
  status: 'PENDING',
  applicantUserId: '0198c0de-0000-7000-8000-00000000000b',
  applicantEmail: 'jane@example.com',
  companyName: 'Acme',
  contactName: 'Jane Doe',
  phone: '+905551112233',
  address: { line1: 'Street 1', city: 'Istanbul', postalCode: '34000', country: 'TR' },
  taxNumber: 'TX-1',
  submittedAt: '2026-12-01T10:00:00.000Z',
  version: 2,
};
const APPROVED: Application = {
  ...ACME,
  status: 'APPROVED',
  decidedAt: '2026-12-02T10:00:00.000Z',
  sellerId: '0198c0de-0000-7000-8000-00000000000a',
  provisioningStatus: 'PENDING',
  version: 3,
};
const LIST = '/api/v1/seller-applications';
const DETAIL = `/admin/seller-applications/${ACME.id}`;

interface Call {
  method: string;
  path: string;
  search: URLSearchParams;
  body: unknown;
}
type Reply = { status?: number; body: unknown };

const calls: Call[] = [];
let respond: (call: Call) => Reply;

const page = (content: Application[]): Reply => ({
  body: {
    content: content.map((a) => ({ ...a, country: a.address.country })),
    page: { number: 0, size: 20, totalElements: content.length, totalPages: content.length },
  },
});
const problem = (status: number, code: string, errors?: object[]): Reply => ({
  status,
  body: { status, code, title: code, errors },
});
const sent = (method: string) => calls.filter((c) => c.method === method);

function open(path: string, roles = ['ADMIN']) {
  vi.mocked(useAuth).mockReturnValue(fakeAuth({ roles }));
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  renderWithProviders(
    <QueryClientProvider client={client}>
      <AppRoutes />
    </QueryClientProvider>,
    [path],
  );
}

beforeEach(() => {
  calls.length = 0;
  respond = (call) => (call.path === LIST ? page([ACME]) : { body: ACME });
  vi.stubGlobal('fetch', async (request: Request) => {
    const url = new URL(request.url);
    const text = await request.text();
    const call: Call = {
      method: request.method,
      path: url.pathname,
      search: url.searchParams,
      body: text ? JSON.parse(text) : undefined,
    };
    calls.push(call);
    const reply = respond(call);
    return new Response(JSON.stringify(reply.body), {
      status: reply.status ?? 200,
      headers: { 'Content-Type': 'application/json' },
    });
  });
});

describe('application list (UC-SELLER-003)', () => {
  it('opens the pending queue from the navigation, newest first', async () => {
    open('/admin');
    const nav = await screen.findByRole('navigation');
    await userEvent.click(await within(nav).findByRole('link', { name: 'Seller applications' }));
    expect(await screen.findByRole('link', { name: 'Acme' })).toHaveAttribute('href', DETAIL);
    expect(screen.getByText('jane@example.com')).toBeInTheDocument();
    expect(sent('GET')[0]?.search.getAll('status')).toEqual(['PENDING']);
    expect(sent('GET')[0]?.search.getAll('sort')).toEqual(['submittedAt,desc']);
  });

  it('sends text and date filters; the end day is included', async () => {
    respond = (call) => page(call.search.has('q') ? [] : [ACME]);
    open('/admin/seller-applications?submittedFrom=2026-12-01&submittedTo=2026-12-05');
    await screen.findByText('Acme');
    const search = sent('GET')[0]?.search;
    expect(search?.get('submittedFrom')).toBe(new Date(2026, 11, 1).toISOString());
    expect(search?.get('submittedTo')).toBe(new Date(2026, 11, 6).toISOString());
    expect(search?.has('status')).toBe(false);

    await userEvent.type(screen.getByLabelText('Search'), 'beta{Enter}');
    expect(await screen.findByText('No applications match the filters')).toBeInTheDocument();
    expect(sent('GET').at(-1)?.search.get('q')).toBe('beta');
    await userEvent.click(screen.getByRole('button', { name: 'Clear filters' }));
    expect(await screen.findByText('Acme')).toBeInTheDocument();
  });

  it('is closed to other roles', async () => {
    open('/admin/seller-applications', ['WAREHOUSE_MANAGER']);
    expect(await screen.findByRole('heading', { name: 'Access denied' })).toBeInTheDocument();
    expect(calls).toHaveLength(0);
  });
});

describe('application detail and decision (UC-SELLER-003 to 005)', () => {
  it('approves the version shown and then shows the provisioning status', async () => {
    respond = (call) => ({ body: call.method === 'POST' ? APPROVED : ACME });
    open(DETAIL);
    expect(await screen.findByText('Street 1, 34000 Istanbul, TR')).toBeInTheDocument();
    expect(screen.getByText('jane@example.com')).toBeInTheDocument();
    await userEvent.click(screen.getByRole('button', { name: 'Approve' }));
    await userEvent.click(await screen.findByRole('button', { name: 'Approve application' }));

    expect(await screen.findByText('The seller account is being set up.')).toBeInTheDocument();
    expect(screen.getByText('0198c0de-0000-7000-8000-00000000000a')).toBeInTheDocument();
    expect(sent('POST')).toMatchObject([
      { path: `${LIST}/${ACME.id}/approve`, body: { version: 2 } },
    ]);
    expect(screen.queryByRole('button', { name: 'Reject' })).not.toBeInTheDocument();
  });

  it('rejects only with a reason', async () => {
    const rejected = { ...ACME, status: 'REJECTED', rejectionReason: 'Incomplete', version: 3 };
    respond = (call) => ({ body: call.method === 'POST' ? rejected : ACME });
    open(DETAIL);
    await userEvent.click(await screen.findByRole('button', { name: 'Reject' }));
    const send = await screen.findByRole('button', { name: 'Reject application' });
    await userEvent.type(screen.getByLabelText(/^Reason/), '   ');
    await userEvent.click(send);
    expect(await screen.findByText('Enter a reason for the rejection.')).toBeInTheDocument();
    expect(sent('POST')).toHaveLength(0);

    await userEvent.type(screen.getByLabelText(/^Reason/), 'Incomplete ');
    await userEvent.click(send);
    await waitFor(() =>
      expect(sent('POST')).toMatchObject([
        { path: `${LIST}/${ACME.id}/reject`, body: { reason: 'Incomplete', version: 2 } },
      ]),
    );
    expect(await screen.findByText('Rejected')).toBeInTheDocument();
    expect(await screen.findByText('Incomplete')).toBeInTheDocument();
  });

  it('shows a server error of the reason at the field', async () => {
    respond = (call) =>
      call.method === 'POST'
        ? problem(422, 'VALIDATION_FAILED', [{ field: 'reason', message: 'too long' }])
        : { body: ACME };
    open(DETAIL);
    await userEvent.click(await screen.findByRole('button', { name: 'Reject' }));
    await userEvent.type(await screen.findByLabelText(/^Reason/), 'x');
    await userEvent.click(screen.getByRole('button', { name: 'Reject application' }));
    expect(await screen.findByText('too long')).toBeInTheDocument();
  });

  it('does not offer a decision on an application someone else has decided', async () => {
    let current = ACME;
    respond = (call) => {
      if (call.method !== 'POST') return { body: current };
      current = APPROVED;
      return problem(409, 'APPLICATION_NOT_PENDING');
    };
    open(DETAIL);
    await userEvent.click(await screen.findByRole('button', { name: 'Reject' }));
    await userEvent.type(await screen.findByLabelText(/^Reason/), 'No');
    await userEvent.click(screen.getByRole('button', { name: 'Reject application' }));
    expect(
      await screen.findByText('This application has already been decided.'),
    ).toBeInTheDocument();
    await waitFor(() =>
      expect(screen.getByRole('button', { name: 'Reject application' })).toBeDisabled(),
    );
    expect(sent('POST')).toHaveLength(1);
  });

  it('looks for the result of the account setup until it is there', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    try {
      respond = () => ({ body: APPROVED });
      open(DETAIL);
      expect(await screen.findByText('The seller account is being set up.')).toBeInTheDocument();
      respond = () => ({ body: { ...APPROVED, provisioningStatus: 'SYNCED' } });
      await vi.advanceTimersByTimeAsync(10_000);
      expect(await screen.findByText('The seller account is ready to use.')).toBeInTheDocument();
      const loaded = calls.length;
      await vi.advanceTimersByTimeAsync(30_000);
      expect(calls).toHaveLength(loaded);
    } finally {
      vi.useRealTimers();
    }
  });

  it('shows that the account setup failed', async () => {
    respond = () => ({ body: { ...APPROVED, provisioningStatus: 'FAILED' } });
    open(DETAIL);
    expect(await screen.findByText('The seller account could not be set up.')).toBeInTheDocument();
  });

  it('shows an error when the application cannot be loaded', async () => {
    respond = () => problem(404, 'RESOURCE_NOT_FOUND');
    open(DETAIL);
    expect(await screen.findByText(/could not find/)).toBeInTheDocument();
  });
});
