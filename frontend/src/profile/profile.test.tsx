import { MantineProvider } from '@mantine/core';
import { Notifications } from '@mantine/notifications';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { act, render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { useAuth } from 'react-oidc-context';
import { createMemoryRouter, RouterProvider } from 'react-router-dom';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { AppRoutes } from '../routes';
import { fakeAuth } from '../test/auth';
import { theme } from '../theme';
import type { Profile } from './api';

vi.mock('react-oidc-context', () => ({ useAuth: vi.fn(), hasAuthParams: () => false }));

const PATH = '/seller/profile';

const PROFILE: Profile = {
  id: 's-1',
  companyName: 'Acme Trading',
  contactName: 'Jane Doe',
  phone: '+905551234567',
  address: {
    line1: '1 Market Street',
    line2: 'Floor 2',
    city: 'Ankara',
    postalCode: '06000',
    region: 'Cankaya',
    country: 'TR',
  },
  taxNumber: 'TR123',
  createdAt: '2026-12-01T10:00:00.000Z',
  updatedAt: '2026-12-01T10:00:00.000Z',
  version: 3,
};

type Reply = { status?: number; body?: unknown } | Error;
interface Call {
  method: string;
  path: string;
  body: Record<string, unknown> | undefined;
}

let calls: Call[];
let stored: Profile;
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
const sent = (method: string) => calls.filter((c) => c.method === method);

/** Holds back the answer to a method until it is released. */
function held(method: string) {
  let release: (reply: Reply) => void = () => {};
  const answer = new Promise<Reply>((resolve) => {
    release = resolve;
  });
  respond = (c) => (c.method === method ? answer : undefined);
  return (reply: Reply) => act(async () => release(reply));
}

beforeEach(() => {
  calls = [];
  stored = PROFILE;
  respond = () => undefined;
  vi.stubGlobal('fetch', async (request: Request) => {
    const text = await request.text();
    const call: Call = {
      method: request.method,
      path: new URL(request.url).pathname,
      body: text ? (JSON.parse(text) as Record<string, unknown>) : undefined,
    };
    calls.push(call);
    let reply = await respond(call);
    if (!reply) {
      if (call.method === 'PUT') {
        stored = { ...stored, ...call.body, version: stored.version + 1 } as Profile;
      }
      reply = { body: stored };
    }
    if (reply instanceof Error) throw reply;
    return new Response(JSON.stringify(reply.body), {
      status: reply.status ?? 200,
      headers: { 'Content-Type': 'application/json' },
    });
  });
});

function open(path = PATH, roles = ['SELLER']) {
  vi.mocked(useAuth).mockReturnValue(fakeAuth({ roles }));
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  // a data router, as in App.tsx: leaving a changed form is blocked by the router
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
  return router;
}

const field = (name: RegExp) => screen.getByRole('textbox', { name });
const contact = () => field(/^Contact person/);
const save = () => screen.getByRole('button', { name: 'Save changes' });
const loaded = () => screen.findByDisplayValue('Acme Trading');

async function retype(input: HTMLElement, value: string) {
  await userEvent.clear(input);
  if (value) await userEvent.type(input, value);
}

describe('view the own profile (UC-SELLER-008)', () => {
  it('is reached from the navigation and shows the profile with a read-only company name', async () => {
    const router = open('/seller');
    const links = await screen.findAllByRole('link', { name: 'Company profile' });
    await userEvent.click(links[0] as HTMLElement);
    expect(await loaded()).toHaveAttribute('readonly');
    expect(router.state.location.pathname).toBe(PATH);
    expect(contact()).toHaveValue('Jane Doe');
    expect(field(/^Phone/)).toHaveValue('+905551234567');
    expect(field(/^Tax number/)).toHaveValue('TR123');
    expect(field(/^Street and number/)).toHaveValue('1 Market Street');
    expect(screen.getByRole('combobox', { name: /^Country/ })).toHaveValue('Türkiye');
    expect(sent('GET').map((c) => c.path)).toEqual(['/api/v1/sellers/me']);
  });

  it('shows a loading state, then a friendly error with a retry', async () => {
    const release = held('GET');
    open();
    expect(await screen.findByText('Loading...')).toBeInTheDocument();
    await release(problem(503, 'SERVICE_UNAVAILABLE'));
    expect(await screen.findByRole('alert')).toHaveTextContent('temporarily unavailable');
    respond = () => undefined;
    await userEvent.click(screen.getByRole('button', { name: 'Try again' }));
    expect(await loaded()).toBeInTheDocument();
  });

  it('shows an empty state when there is no seller row (E1)', async () => {
    respond = () => problem(404, 'RESOURCE_NOT_FOUND');
    open();
    expect(await screen.findByText('No company profile found')).toBeInTheDocument();
    respond = () => undefined;
    await userEvent.click(screen.getByRole('button', { name: 'Try again' }));
    expect(await loaded()).toBeInTheDocument();
  });

  it('is not open to warehouse staff or admins (E4)', async () => {
    open(PATH, ['ADMIN']);
    expect(await screen.findByRole('heading', { name: 'Access denied' })).toBeInTheDocument();
    expect(calls).toHaveLength(0);
  });
});

describe('update the own profile (UC-SELLER-008)', () => {
  it('sends the editable fields with the version, and the next save uses the new one', async () => {
    open();
    await loaded();
    await retype(contact(), '  John Roe ');
    await retype(field(/^Phone/), '+90 (555) 999-88.77');
    await userEvent.click(save());
    expect(await screen.findByText('Your profile was saved.')).toBeInTheDocument();
    expect(sent('PUT')[0]?.body).toEqual({
      contactName: 'John Roe',
      phone: '+905559998877',
      taxNumber: 'TR123',
      address: PROFILE.address,
      version: 3,
    });
    expect(contact()).toHaveValue('John Roe');
    expect(field(/^Phone/)).toHaveValue('+905559998877');

    await userEvent.click(save());
    await waitFor(() => expect(sent('PUT')).toHaveLength(2));
    expect(sent('PUT')[1]?.body).toMatchObject({ version: 4 });
  });

  it('leaves cleared optional fields out, which clears them (A1)', async () => {
    open();
    await loaded();
    for (const name of [/^Tax number/, /^Address line 2/, /^Postal code/, /^Region/]) {
      await userEvent.clear(field(name));
    }
    await userEvent.click(save());
    await screen.findByText('Your profile was saved.');
    expect(sent('PUT')[0]?.body).toEqual({
      contactName: 'Jane Doe',
      phone: '+905551234567',
      address: { line1: '1 Market Street', city: 'Ankara', country: 'TR' },
      version: 3,
    });
  });

  it('does not send invalid input', async () => {
    open();
    await loaded();
    await retype(contact(), ' ');
    await retype(field(/^Phone/), '05551234567');
    await retype(field(/^City/), '');
    await userEvent.click(save());
    expect(contact()).toHaveAccessibleDescription('Enter a contact person');
    expect(field(/^Phone/)).toHaveAccessibleDescription(/country code/);
    expect(field(/^City/)).toHaveAccessibleDescription('Enter the city');
    expect(sent('PUT')).toHaveLength(0);
  });

  it('shows the errors of the server at their fields and the others above the form (E3)', async () => {
    respond = (c) =>
      c.method === 'PUT'
        ? problem(422, 'VALIDATION_FAILED', [
            ['address.city', 'City refused'],
            ['companyName', 'can only be changed by an admin'],
          ])
        : undefined;
    open();
    await loaded();
    await userEvent.click(save());
    expect(await screen.findByRole('alert')).toHaveTextContent(
      'companyName: can only be changed by an admin',
    );
    expect(screen.getByRole('alert')).toHaveTextContent('Your profile was not saved');
    expect(field(/^City/)).toHaveAccessibleDescription('City refused');
    expect(screen.queryByRole('button', { name: /reload/i })).not.toBeInTheDocument();
  });

  it('locks the fields during a save, sends once and gives the focus back', async () => {
    const release = held('PUT');
    open();
    await loaded();
    const input = contact();
    await userEvent.type(input, '{Enter}{Enter}');
    await waitFor(() => expect(sent('PUT')).toHaveLength(1));
    expect(input).toBeDisabled();
    expect(screen.getByRole('combobox', { name: /^Country/ })).toBeDisabled();
    // a browser drops the focus of a disabled field, jsdom does not
    act(() => input.blur());
    await release(problem(422, 'VALIDATION_FAILED', [['contactName', 'Name refused']]));
    await waitFor(() => expect(input).toBeEnabled());
    expect(input).toHaveFocus();
    expect(sent('PUT')).toHaveLength(1);
  });

  it('offers a reload after a version conflict, without blaming someone else (E2)', async () => {
    respond = (c) => (c.method === 'PUT' ? problem(409, 'CONCURRENT_MODIFICATION') : undefined);
    open();
    await loaded();
    await retype(contact(), 'My Name');
    await userEvent.click(save());
    const alert = await screen.findByRole('alert');
    expect(alert).toHaveTextContent('possibly by an earlier attempt of yours');
    expect(alert).not.toHaveTextContent('Someone else');
    expect(contact()).toHaveValue('My Name');

    respond = () => undefined;
    stored = { ...PROFILE, contactName: 'Stored Name', version: 8 };
    await userEvent.click(screen.getByRole('button', { name: 'Discard my changes and reload' }));
    await waitFor(() => expect(contact()).toHaveValue('Stored Name'));
    expect(screen.queryByRole('alert')).not.toBeInTheDocument();
    await userEvent.click(save());
    await waitFor(() => expect(sent('PUT')).toHaveLength(2));
    expect(sent('PUT')[1]?.body).toMatchObject({ version: 8 });
  });

  it('keeps the typed input when the reload fails', async () => {
    respond = (c) => (c.method === 'PUT' ? problem(409, 'CONCURRENT_MODIFICATION') : undefined);
    open();
    await loaded();
    await retype(contact(), 'My Name');
    await userEvent.click(save());
    await screen.findByRole('alert');
    respond = () => new TypeError('offline');
    await userEvent.click(screen.getByRole('button', { name: 'Discard my changes and reload' }));
    expect(
      await screen.findByText('Your profile could not be loaded. Please try again.'),
    ).toBeInTheDocument();
    expect(contact()).toHaveValue('My Name');
  });

  it.each<[string, Reply]>([
    ['no answer', new TypeError('offline')],
    ['a server error', problem(500, 'INTERNAL_ERROR')],
  ])('does not claim that nothing was saved after %s', async (_name, reply) => {
    respond = (c) => (c.method === 'PUT' ? reply : undefined);
    open();
    await loaded();
    await userEvent.click(save());
    const alert = await screen.findByRole('alert');
    expect(alert).toHaveTextContent('We could not confirm that your profile was saved');
    expect(alert).not.toHaveTextContent('was not saved');
    expect(
      screen.getByRole('button', { name: 'Discard my changes and reload' }),
    ).toBeInTheDocument();
  });
});

describe('leaving the profile', () => {
  const leave = (router: ReturnType<typeof open>) =>
    act(() => router.navigate('/seller', { replace: false }));

  it('asks only when something was changed', async () => {
    const router = open();
    await loaded();
    await userEvent.type(contact(), ' Jr');
    await leave(router);
    expect(await screen.findByText('Your changes on your profile are not saved.')).toBeVisible();
    await userEvent.click(screen.getByRole('button', { name: 'Keep editing' }));
    expect(router.state.location.pathname).toBe(PATH);
    await userEvent.click(save());
    await screen.findByText('Your profile was saved.');
    await leave(router);
    expect(router.state.location.pathname).toBe('/seller');
  });

  it('does not come back when the save ends after the seller has left', async () => {
    const release = held('PUT');
    const router = open();
    await loaded();
    await userEvent.type(contact(), ' Jr');
    await userEvent.click(save());
    await leave(router);
    await userEvent.click(await screen.findByRole('button', { name: 'Discard changes' }));
    await release({ body: { ...PROFILE, contactName: 'Jane Doe Jr', version: 4 } });
    expect(await screen.findByText('Your profile was saved.')).toBeInTheDocument();
    expect(router.state.location.pathname).toBe('/seller');
  });

  it('lets the seller go when the save ends while they are asked', async () => {
    const release = held('PUT');
    const router = open();
    await loaded();
    await userEvent.type(contact(), ' Jr');
    await userEvent.click(save());
    await leave(router);
    expect(await screen.findByText(/still being saved/)).toBeInTheDocument();
    await release({ body: { ...PROFILE, contactName: 'Jane Doe Jr', version: 4 } });
    await waitFor(() => expect(router.state.location.pathname).toBe('/seller'));
  });
});
