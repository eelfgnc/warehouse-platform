import { MantineProvider } from '@mantine/core';
import { Notifications, notifications } from '@mantine/notifications';
import { focusManager, QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { render, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { useAuth } from 'react-oidc-context';
import { createMemoryRouter, RouterProvider } from 'react-router-dom';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { AppRoutes } from '../routes';
import { fakeAuth } from '../test/auth';
import { theme } from '../theme';
import type { StaffOrder } from './staffTypes';

vi.mock('react-oidc-context', () => ({ useAuth: vi.fn(), hasAuthParams: () => false }));

const ID = '0198c0de-0000-7000-8000-000000000201';
const SELLER = '0198c0de-0000-7000-8000-000000000301';
const API = '/api/v1/ops/fulfillment-orders';

const ORDER: StaffOrder = {
  id: ID,
  orderNumber: 'FO-00000201',
  type: 'STANDARD',
  status: 'SHIPPED',
  sellerId: SELLER,
  recipient: {
    name: 'Ada Buyer',
    phone: '+15551234567',
    email: 'ada@example.test',
    address: { line1: '5 Elm Street', city: 'Springfield', country: 'US' },
  },
  lines: [],
  pickList: [],
  packingAttachmentIds: [],
  carrier: 'UPS',
  trackingNumber: '1Z-OLD',
  shippedAt: '2026-12-03T10:00:00.000Z',
  createdAt: '2026-12-01T10:00:00.000Z',
  updatedAt: '2026-12-03T10:00:00.000Z',
  version: 7,
};

interface Sent {
  path: string;
  body: { version: number; carrier: string; trackingNumber: string };
  key: string | null;
}
type Reply = { status?: number; body: unknown };
const problem = (status: number, code: string, errors?: object[]): Reply => ({
  status,
  body: { status, code, title: code, errors },
});

const sent: Sent[] = [];
let order: StaffOrder;
/** Answers the correction; may throw to lose the answer. */
let write: (call: Sent) => Reply;

/** What the service does: equal values change nothing (BR-6). */
const corrected = ({ body }: Sent): Reply => {
  if (body.carrier !== order.carrier || body.trackingNumber !== order.trackingNumber) {
    const { carrier, trackingNumber } = body;
    order = { ...order, carrier, trackingNumber, version: order.version + 1 };
  }
  return { body: order };
};

beforeEach(() => {
  sent.length = 0;
  order = ORDER;
  write = corrected;
  notifications.clean();
  vi.stubGlobal('fetch', async (request: Request) => {
    const path = new URL(request.url).pathname;
    let reply: Reply = problem(404, 'RESOURCE_NOT_FOUND');
    if (request.method === 'POST') {
      const call: Sent = {
        path,
        body: JSON.parse(await request.text()) as Sent['body'],
        key: request.headers.get('Idempotency-Key'),
      };
      sent.push(call);
      reply = write(call);
    } else if (path === `${API}/${ID}`) {
      reply = { body: order };
    }
    return new Response(JSON.stringify(reply.body), {
      status: reply.status ?? 200,
      headers: { 'Content-Type': 'application/json' },
    });
  });
});

afterEach(() => focusManager.setFocused(undefined));

function open(roles: string[] = ['WAREHOUSE_MANAGER']) {
  vi.mocked(useAuth).mockReturnValue(fakeAuth({ roles }));
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  const router = createMemoryRouter([{ path: '*', element: <AppRoutes /> }], {
    initialEntries: [`/warehouse/orders/${ID}`],
  });
  render(
    <MantineProvider theme={theme} env="test">
      <Notifications />
      <QueryClientProvider client={client}>
        <RouterProvider router={router} />
      </QueryClientProvider>
    </MantineProvider>,
  );
  return userEvent.setup();
}

const heading = () => screen.findByRole('heading', { name: ORDER.orderNumber });
const action = () => screen.queryByRole('button', { name: 'Correct tracking' });

async function openDialog(roles?: string[]) {
  const user = open(roles);
  await user.click(await screen.findByRole('button', { name: 'Correct tracking' }));
  const dialog = within(await screen.findByRole('dialog'));
  const carrier = dialog.getByRole('textbox', { name: /Carrier/ });
  const tracking = dialog.getByRole('textbox', { name: /Tracking number/ });
  const save = dialog.getByRole('button', { name: 'Save correction' });
  const type = async (field: HTMLElement, value: string) => {
    await user.clear(field);
    if (value) await user.type(field, value);
  };
  return { user, dialog, carrier, tracking, save, type };
}

const trackingRow = () =>
  within(screen.getByRole('table', { name: 'Order', hidden: true })).getByRole('row', {
    name: /^Tracking number/,
    hidden: true,
  });

/** Lets the open page read the order again, as coming back to the tab does. */
function comeBack() {
  focusManager.setFocused(false);
  focusManager.setFocused(true);
}

describe('correcting the tracking of a shipped order', () => {
  it.each<[string, Partial<StaffOrder>, boolean]>([
    ['WAREHOUSE_MANAGER', {}, true],
    ['ADMIN', {}, true],
    ['WAREHOUSE_WORKER', {}, false],
    ['ADMIN', { status: 'PACKED' }, false],
    ['ADMIN', { status: 'CANCELLED' }, false],
    ['ADMIN', { type: 'RETURN_TO_SELLER' }, false],
  ])('offers it to %s for %o: %s', async (role, change, offered) => {
    order = { ...ORDER, ...change };
    open([role]);
    await heading();
    expect(Boolean(action())).toBe(offered);
  });

  it('sends the trimmed values with version and key and shows them', async () => {
    const { user, dialog, carrier, tracking, save, type } = await openDialog();
    expect(carrier).toHaveValue('UPS');
    expect(tracking).toHaveValue('1Z-OLD');
    expect(dialog.getByText(/seller is not notified/)).toBeInTheDocument();
    await type(tracking, ' 1Z-NEW ');
    await user.click(save);
    expect(
      await screen.findByText(`Tracking of ${ORDER.orderNumber} was corrected.`),
    ).toBeInTheDocument();
    expect(sent[0]).toMatchObject({
      path: `${API}/${ID}/correct-tracking`,
      body: { version: 7, carrier: 'UPS', trackingNumber: '1Z-NEW' },
    });
    expect(sent[0]?.key).toBeTruthy();
    expect(trackingRow()).toHaveTextContent('1Z-NEW');

    // a second correction starts from the new values
    await user.click(screen.getByRole('button', { name: 'Correct tracking' }));
    const again = within(await screen.findByRole('dialog'));
    expect(again.getByRole('textbox', { name: /Tracking number/ })).toHaveValue('1Z-NEW');
  });

  it('says that nothing changed when the values are the stored ones', async () => {
    const { user, save } = await openDialog();
    await user.click(save);
    expect(await screen.findByText(/Nothing to change/)).toBeInTheDocument();
    expect(sent[0]?.body.version).toBe(7);
  });

  it('refuses blank and too long values without sending', async () => {
    const { user, dialog, carrier, tracking, save, type } = await openDialog();
    await type(carrier, '   ');
    await type(tracking, '');
    await user.click(save);
    expect(await dialog.findByText('Enter the carrier')).toBeInTheDocument();
    expect(dialog.getByText('Enter the tracking number')).toBeInTheDocument();

    await user.clear(carrier);
    await user.click(carrier);
    await user.paste('c'.repeat(101));
    await user.click(tracking);
    await user.paste('t'.repeat(101));
    await user.click(save);
    expect(await dialog.findAllByText('At most 100 characters')).toHaveLength(2);
    expect(sent).toHaveLength(0);
  });

  it('maps field errors of the answer to the form', async () => {
    write = () =>
      problem(422, 'VALIDATION_FAILED', [{ field: 'carrier', message: 'must not contain NUL' }]);
    const { user, dialog, save } = await openDialog();
    await user.click(save);
    expect(await dialog.findByText('must not contain NUL')).toBeInTheDocument();
  });

  it.each<[number, string, RegExp]>([
    [422, 'TRACKING_NUMBER_REQUIRED', /Enter the tracking number\./],
    [409, 'INVALID_STATE_TRANSITION', /not possible in the current state/],
    [404, 'RESOURCE_NOT_FOUND', /could not find/],
    [403, 'ACCESS_DENIED', /do not have permission/],
  ])('explains %i %s', async (status, code, message) => {
    write = () => problem(status, code);
    const { user, dialog, save } = await openDialog();
    await user.click(save);
    expect(await dialog.findByText(message)).toBeInTheDocument();
    expect(dialog.getByText('The correction was not saved')).toBeInTheDocument();
  });

  it('shows the values of somebody else and keeps what was typed', async () => {
    write = () => {
      order = { ...order, carrier: 'DHL', trackingNumber: 'THEIRS', version: 8 };
      return problem(409, 'CONCURRENT_MODIFICATION');
    };
    const { user, dialog, carrier, tracking, save, type } = await openDialog();
    await type(tracking, 'MINE');
    await user.click(save);
    expect(await dialog.findByText('Continue with the stored values')).toBeInTheDocument();
    expect(dialog.getByText(/Stored now:/)).toHaveTextContent(
      'carrier DHL, tracking number THEIRS',
    );
    expect(tracking).toHaveValue('MINE');
    expect(save).toBeDisabled();
    // one explanation, not two
    expect(dialog.queryByText('The correction was not saved')).not.toBeInTheDocument();

    write = corrected;
    await user.click(dialog.getByRole('button', { name: 'Continue with the stored values' }));
    // the untouched field follows, so their carrier is not overwritten with the old one
    expect(carrier).toHaveValue('DHL');
    expect(tracking).toHaveValue('MINE');
    await user.click(save);
    expect(await screen.findByText(/was corrected/)).toBeInTheDocument();
    expect(sent[1]?.body).toEqual({ version: 8, carrier: 'DHL', trackingNumber: 'MINE' });
    expect(sent[1]?.key).not.toBe(sent[0]?.key);
  });

  it('notices a change that arrives while the dialog is open', async () => {
    const { dialog, tracking, save, type } = await openDialog();
    await type(tracking, 'MINE');
    order = { ...order, trackingNumber: 'THEIRS', version: 8 };
    comeBack();
    expect(await dialog.findByText('Continue with the stored values')).toBeInTheDocument();
    expect(tracking).toHaveValue('MINE');
    expect(save).toBeDisabled();
  });

  it('keeps what was typed when the dialog is closed and opened again', async () => {
    const { user, dialog, tracking, type } = await openDialog();
    await type(tracking, 'DRAFT');
    await user.click(dialog.getByRole('button', { name: 'Cancel' }));
    await user.click(screen.getByRole('button', { name: 'Correct tracking' }));
    const again = within(await screen.findByRole('dialog'));
    expect(again.getByRole('textbox', { name: /Tracking number/ })).toHaveValue('DRAFT');
    expect(sent).toHaveLength(0);
  });

  it('repeats a lost command with the same key', async () => {
    write = () => {
      write = corrected;
      throw new TypeError('network');
    };
    const { user, dialog, tracking, save, type } = await openDialog();
    await type(tracking, 'MINE');
    await user.click(save);
    expect(await dialog.findByText(/could not confirm/)).toBeInTheDocument();
    await waitFor(() => expect(save).toBeEnabled());
    await user.click(save);
    expect(await screen.findByText(/was corrected/)).toBeInTheDocument();
    expect(sent).toHaveLength(2);
    expect(sent[1]?.key).toBe(sent[0]?.key);
  });

  it('says so when the lost command had worked', async () => {
    write = (call) => {
      corrected(call);
      throw new TypeError('network');
    };
    const { user, dialog, tracking, save, type } = await openDialog();
    await type(tracking, 'MINE');
    await user.click(save);
    expect(await dialog.findByText(/There is nothing left to do/)).toBeInTheDocument();
    expect(save).toBeDisabled();
    expect(dialog.queryByText('Continue with the stored values')).not.toBeInTheDocument();
    expect(dialog.getByRole('button', { name: 'Close' })).toBeInTheDocument();
  });
});
