import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { fireEvent, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { useAuth } from 'react-oidc-context';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { AppRoutes } from '../routes';
import { fakeAuth } from '../test/auth';
import { renderWithProviders } from '../test/render';
import type { OwnApplication } from './api';
import { COUNTRY_OPTIONS } from '../address/countries';

vi.mock('react-oidc-context', () => ({ useAuth: vi.fn(), hasAuthParams: () => false }));

const PENDING: OwnApplication = {
  id: '0198c0de-0000-7000-8000-000000000001',
  status: 'PENDING',
  companyName: 'Acme',
  contactName: 'Jane Doe',
  phone: '+905551112233',
  address: { line1: 'Street 1', city: 'Izmir', country: 'TR' },
  submittedAt: '2026-12-01T10:00:00.000Z',
  version: 0,
};
const REJECTED: OwnApplication = {
  ...PENDING,
  status: 'REJECTED',
  rejectionReason: 'The tax number is missing.',
};
const APPROVED: OwnApplication = { ...PENDING, status: 'APPROVED', sellerId: PENDING.id };

type Reply = { status?: number; body: unknown };
const problem = (status: number, code: string, errors?: object[]): Reply => ({
  status,
  body: { status, code, title: code, errors },
});
const NONE = problem(404, 'RESOURCE_NOT_FOUND');

const posts: { body: unknown; key: string | null }[] = [];
let own: Reply;
let answer: () => Reply;

beforeEach(() => {
  posts.length = 0;
  own = NONE;
  answer = () => ({ status: 201, body: PENDING });
  vi.stubGlobal('fetch', async (request: Request) => {
    let reply = own;
    if (request.method === 'POST') {
      posts.push({ body: await request.json(), key: request.headers.get('Idempotency-Key') });
      reply = answer();
    } else {
      expect(new URL(request.url).pathname).toBe('/api/v1/seller-applications/me');
    }
    return new Response(JSON.stringify(reply.body), {
      status: reply.status ?? 200,
      headers: { 'Content-Type': 'application/json' },
    });
  });
});

function open(auth = fakeAuth({ roles: ['default-roles-warehouse'] }), path = '/') {
  vi.mocked(useAuth).mockReturnValue(auth);
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  const ui = (
    <QueryClientProvider client={client}>
      <AppRoutes />
    </QueryClientProvider>
  );
  renderWithProviders(ui, [path]);
  return auth;
}

async function fillIn() {
  const type = async (label: RegExp, text: string) =>
    fireEvent.change(await screen.findByLabelText(label), { target: { value: text } });
  await type(/^Company name/, ' Acme ');
  await type(/^Contact person/, 'Jane Doe');
  await type(/^Phone/, '+90 (555) 111-22 33');
  await type(/^Street and number/, 'Street 1');
  await type(/^City/, 'Izmir');
  const country = screen.getByRole('combobox', { name: /^Country/ });
  await userEvent.click(country);
  fireEvent.change(country, { target: { value: 'Germany' } });
  await userEvent.click(await screen.findByText('Germany'));
}
const sendForm = () => userEvent.click(screen.getByRole('button', { name: 'Send application' }));

describe('applicant area (UC-SELLER-001, UC-SELLER-002)', () => {
  it('shows the form to a user without an application and sends it', async () => {
    open();
    await fillIn();
    await sendForm();
    expect(await screen.findByText('Your application is being reviewed')).toBeInTheDocument();
    expect(posts).toHaveLength(1);
    expect(posts[0]?.body).toEqual({
      companyName: 'Acme',
      contactName: 'Jane Doe',
      phone: '+905551112233',
      address: { line1: 'Street 1', city: 'Izmir', country: 'DE' },
    });
    expect(posts[0]?.key).toMatch(/^[0-9a-f-]{36}$/);
  });

  it('checks the fields before sending', async () => {
    open();
    await screen.findByRole('button', { name: 'Send application' });
    await userEvent.type(screen.getByLabelText(/^Phone/), '0555');
    await sendForm();
    for (const text of ['Enter the company name', 'Enter the city', 'Select a country']) {
      expect(screen.getByText(text)).toBeInTheDocument();
    }
    expect(screen.getByText(/Enter the number with \+/)).toBeInTheDocument();
    expect(posts).toHaveLength(0);
  });

  it('shows server errors at the fields and repeats the same content with the same key', async () => {
    open();
    await fillIn();
    answer = () =>
      problem(422, 'VALIDATION_FAILED', [
        { field: 'address.city', code: 'X', message: 'must be shorter' },
      ]);
    await sendForm();
    expect(await screen.findByText('must be shorter')).toBeInTheDocument();
    answer = () => problem(503, 'SERVICE_UNAVAILABLE');
    await sendForm();
    expect(await screen.findByText(/temporarily unavailable/)).toBeInTheDocument();
    expect(posts[1]?.key).toBe(posts[0]?.key);
    await userEvent.type(screen.getByLabelText(/^Tax number/), 'T1');
    await sendForm();
    await waitFor(() => expect(posts).toHaveLength(3));
    expect(posts[2]?.key).not.toBe(posts[0]?.key);
  });

  it.each([
    ['APPLICATION_ALREADY_PENDING', PENDING, 'Your application is being reviewed'],
    ['ALREADY_A_SELLER', APPROVED, 'Your application was approved'],
  ])('shows the existing application after 409 %s', async (code, existing, title) => {
    open();
    await fillIn();
    answer = () => problem(409, code);
    own = { body: existing };
    await sendForm();
    expect(await screen.findByText(title)).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Send application' })).not.toBeInTheDocument();
  });

  it('shows the reason of a rejection and starts a new application from the old one', async () => {
    own = { body: REJECTED };
    open();
    expect(await screen.findByText('The tax number is missing.')).toBeInTheDocument();
    await userEvent.click(screen.getByRole('button', { name: 'Apply again' }));
    expect(screen.getByLabelText(/^Company name/)).toHaveValue('Acme');
    await userEvent.click(screen.getByRole('button', { name: 'Cancel' }));
    expect(screen.getByText('Your application was rejected')).toBeInTheDocument();
    await userEvent.click(screen.getByRole('button', { name: 'Apply again' }));
    await userEvent.type(screen.getByLabelText(/^Tax number/), 'T1');
    await sendForm();
    expect(await screen.findByText('Your application is being reviewed')).toBeInTheDocument();
    expect(posts[0]?.body).toMatchObject({ taxNumber: 'T1', address: { country: 'TR' } });
  });

  it('shows the reason when the second application is rejected too', async () => {
    own = { body: REJECTED };
    open();
    await userEvent.click(await screen.findByRole('button', { name: 'Apply again' }));
    const second = { ...PENDING, id: '0198c0de-0000-7000-8000-000000000002' };
    answer = () => ({ status: 201, body: second });
    own = { body: second };
    await sendForm();
    expect(await screen.findByText('Your application is being reviewed')).toBeInTheDocument();
    own = { body: { ...second, status: 'REJECTED', rejectionReason: 'Unknown company.' } };
    fireEvent(window, new Event('visibilitychange')); // the user comes back to the tab
    expect(await screen.findByText('Unknown company.')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Send application' })).not.toBeInTheDocument();
  });

  it('fetches a new token after the approval and says when the role is not there yet', async () => {
    own = { body: APPROVED };
    const auth = open();
    await userEvent.click(
      await screen.findByRole('button', { name: 'Continue to the seller area' }),
    );
    expect(await screen.findByText(/not ready yet/)).toBeInTheDocument();
    expect(auth.signinSilent).toHaveBeenCalledTimes(1);
  });

  it('shows an error when the application cannot be loaded', async () => {
    own = problem(500, 'INTERNAL_ERROR');
    open();
    expect(await screen.findByText(/went wrong on our side/)).toBeInTheDocument();
  });

  it('is where users without a role land from every address', async () => {
    open(undefined, '/seller/products');
    expect(await screen.findByRole('heading', { name: 'Apply as a seller' })).toBeInTheDocument();
    expect(screen.getByRole('navigation')).toBeEmptyDOMElement();
  });

  it.each([
    ['ADMIN', 'Admin area'],
    // what happens on this page when the renewed token carries the new role
    ['SELLER', 'Seller area'],
  ])('sends a user with the role %s to their own area', async (role, heading) => {
    open(fakeAuth({ roles: [role] }), '/apply');
    expect(await screen.findByRole('heading', { name: heading })).toBeInTheDocument();
  });
});

describe('welcome page', () => {
  it('offers sign-in and registration', async () => {
    const auth = open(fakeAuth({ authenticated: false }));
    await userEvent.click(screen.getByRole('button', { name: 'Sign in' }));
    expect(auth.signinRedirect).toHaveBeenLastCalledWith({ state: { returnTo: '/' } });
    await userEvent.click(screen.getByRole('button', { name: 'Register' }));
    expect(auth.signinRedirect).toHaveBeenLastCalledWith({
      state: { returnTo: '/' },
      prompt: 'create',
    });
    expect(auth.signinRedirect).toHaveBeenCalledTimes(2);
  });
});

it('lists every country once, by name', () => {
  expect(new Set(COUNTRY_OPTIONS.map((c) => c.value)).size).toBe(249);
  expect(COUNTRY_OPTIONS.filter((c) => c.label === c.value)).toEqual([]);
});
