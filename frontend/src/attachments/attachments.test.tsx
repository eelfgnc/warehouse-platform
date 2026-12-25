import { MantineProvider } from '@mantine/core';
import { Notifications, notifications } from '@mantine/notifications';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { act, render, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { useAuth } from 'react-oidc-context';
import { createMemoryRouter, RouterProvider } from 'react-router-dom';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import type { Shipment } from '../inbound/types';
import type { StaffOrder } from '../orders/staffTypes';
import type { Order } from '../orders/types';
import { AppRoutes } from '../routes';
import { fakeAuth } from '../test/auth';
import { ID as SHIPMENT_ID, RECEIVED, SELLER, WH } from '../test/staffShipment';
import { theme } from '../theme';
import { downloadName, displayName, fileProblem, MAX_BYTES } from './rules';

vi.mock('react-oidc-context', () => ({ useAuth: vi.fn(), hasAuthParams: () => false }));
Element.prototype.scrollIntoView ??= () => {};

const ORDER_ID = '0198c0de-0000-7000-8000-000000000201';
const PACK = `/api/v1/ops/fulfillment-orders/${ORDER_ID}`;
const INSPECT = `/api/v1/ops/inbound-shipments/${SHIPMENT_ID}`;

const RECIPIENT = {
  name: 'Ada Buyer',
  phone: '+15551234567',
  email: 'ada@example.test',
  address: { line1: '5 Elm Street', city: 'Springfield', country: 'US' },
};

const ORDER: StaffOrder = {
  id: ORDER_ID,
  orderNumber: 'FO-00000201',
  type: 'STANDARD',
  status: 'PICKED',
  sellerId: SELLER,
  warehouseId: WH,
  recipient: RECIPIENT,
  lines: [],
  pickList: [],
  packingAttachmentIds: [],
  createdAt: '2026-12-01T10:00:00.000Z',
  updatedAt: '2026-12-02T10:00:00.000Z',
  version: 5,
};

const SELLER_ORDER: Order = {
  id: ORDER_ID,
  orderNumber: 'FO-00000201',
  type: 'STANDARD',
  status: 'PACKED',
  recipient: RECIPIENT,
  lines: [],
  packingAttachmentIds: ['photo-1', 'scan-2', 'gone-3'],
  createdAt: '2026-12-01T10:00:00.000Z',
  updatedAt: '2026-12-02T10:00:00.000Z',
  version: 6,
};

const metadata = (id: string, contentType = 'image/jpeg', fileName = `${id}.jpg`) => ({
  id,
  fileName,
  contentType,
  sizeBytes: 3,
  checksumSha256: 'x',
  createdAt: '2026-12-02T10:00:00.000Z',
  uploadedByRole: 'WAREHOUSE_WORKER',
  linked: true,
  version: 1,
});

interface Call {
  method: string;
  path: string;
  body: string;
  key: string | null;
  signal: AbortSignal;
}
type Reply = { status?: number; body?: unknown; type?: string };
const problem = (status: number, code: string, errors?: object[]): Reply => ({
  status,
  body: { status, code, title: code, errors },
});

const calls: Call[] = [];
/** The parts of the uploads, in order. */
const parts: [string, unknown][] = [];
let respond: (call: Call) => Reply | undefined | Promise<Reply | undefined>;
let uploaded = 0;
let urls = 0;
const created = vi.fn<(blob: Blob) => string>(() => `blob:${(urls += 1)}`);
const revoked = vi.fn();

beforeEach(() => {
  calls.length = 0;
  parts.length = 0;
  uploaded = 0;
  respond = () => undefined;
  created.mockClear();
  revoked.mockClear();
  URL.createObjectURL = created;
  URL.revokeObjectURL = revoked;
  act(() => notifications.clean());
  // the parts are only recorded: Vitest cannot turn a jsdom file into a request body
  vi.spyOn(FormData.prototype, 'append').mockImplementation((...args) => {
    parts.push([args[0], args[1]]);
  });
  vi.stubGlobal('fetch', async (request: Request) => {
    const call: Call = {
      method: request.method,
      path: new URL(request.url).pathname,
      body: await request.text(),
      key: request.headers.get('Idempotency-Key'),
      signal: request.signal,
    };
    calls.push(call);
    const reply = (await respond(call)) ?? standard(call);
    const type = reply.type ?? 'application/json';
    const body = reply.status === 204 ? null : reply.type ? 'abc' : JSON.stringify(reply.body);
    return new Response(body, { status: reply.status ?? 200, headers: { 'Content-Type': type } });
  });
});

function standard({ method, path }: Call): Reply {
  if (method === 'POST' && path === '/api/v1/attachments') {
    uploaded += 1;
    return { status: 201, body: metadata(`a-${uploaded}`) };
  }
  if (method === 'DELETE') return { status: 204 };
  if (path === PACK) return { body: ORDER };
  if (path === INSPECT) return { body: RECEIVED };
  if (method === 'POST' && path === `${PACK}/pack`) {
    return { body: { ...ORDER, status: 'PACKED', version: 6 } };
  }
  if (method === 'POST' && path === `${INSPECT}/inspect`) {
    return { body: { ...RECEIVED, status: 'COMPLETED' } };
  }
  return problem(404, 'RESOURCE_NOT_FOUND');
}

const posted = (end: string) => calls.filter((c) => c.method === 'POST' && c.path.endsWith(end));
const json = (call: Call | undefined) => JSON.parse(call?.body ?? '{}') as Record<string, unknown>;
const deleted = () => calls.filter((c) => c.method === 'DELETE').map((c) => c.path);

function open(path: string, roles: string[] = ['WAREHOUSE_WORKER']) {
  vi.mocked(useAuth).mockReturnValue(fakeAuth({ roles }));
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
  return { router, user: userEvent.setup({ applyAccept: false }) };
}

const photo = (name: string, type = 'image/jpeg', size?: number) => {
  const file = new File(['abc'], name, { type });
  if (size !== undefined) Object.defineProperty(file, 'size', { value: size });
  return file;
};

const button = (name: string) => screen.getByRole('button', { name });
/** The hidden file input behind "Add files" of a group. */
const fileInput = (group: string) =>
  screen
    .getByRole('group', { name: group })
    .querySelector<HTMLInputElement>('input[type="file"][multiple]') as HTMLInputElement;
const tile = (name: string) => screen.getByRole('listitem', { name });
const uploadedTile = (name: string) =>
  waitFor(() => expect(within(tile(name)).queryByRole('status')).not.toBeInTheDocument());

async function openPack() {
  const view = open(`/warehouse/orders/${ORDER_ID}/pack`);
  await screen.findByRole('heading', { name: 'Pack FO-00000201' });
  for (const name of [/^Weight \(/, /^Length/, /^Width/, /^Height/]) {
    await view.user.type(screen.getByRole('textbox', { name }), '10');
  }
  return view;
}
const confirmPacking = () => button('Confirm packing');
const add = (user: ReturnType<typeof userEvent.setup>, ...files: File[]) =>
  user.upload(fileInput('Packing photos'), files);

describe('file rules (UC-ATTACHMENT-001)', () => {
  it('checks type and size before anything is uploaded', () => {
    expect(fileProblem(photo('a.jpg'))).toBeUndefined();
    expect(fileProblem(photo('a.pdf', 'application/pdf', MAX_BYTES))).toBeUndefined();
    expect(fileProblem(photo('a.jpg', 'image/jpeg', MAX_BYTES + 1))).toBe(
      'a.jpg: the file has 10.1 MiB, the limit is 10 MiB.',
    );
    expect(fileProblem(photo('a.jpg', 'image/jpeg', 0))).toBe('a.jpg: the file is empty.');
    for (const type of ['image/svg+xml', 'text/html', 'image/heic', '']) {
      expect(fileProblem(photo('x', type))).toContain('only JPEG, PNG, WebP and PDF');
    }
  });

  it('treats file names as untrusted text', () => {
    expect(displayName('in\u202Egpj.exe\u0000')).toBe('ingpj.exe');
    expect(displayName('\u0007')).toBe('file');
    expect(downloadName('scan.PDF', 'application/pdf')).toBe('scan.PDF');
    expect(downloadName('evil.html', 'application/pdf')).toBe('evil.html.pdf');
    expect(downloadName('../a/b.jpeg', 'image/jpeg')).toBe('.._a_b.jpeg');
    expect(downloadName('a.svg', 'application/octet-stream')).toBe('a.svg.bin');
  });
});

describe('packing photos (UC-ATTACHMENT-001, UC-FULFILLMENT-011)', () => {
  it('uploads for the seller of the order and sends the IDs with the packing', async () => {
    const { user } = await openPack();
    await add(user, photo('one.jpg'), photo('two.pdf', 'application/pdf'));
    await uploadedTile('one.jpg');
    await uploadedTile('two.pdf');
    expect(screen.getByText(/2 of 10 added/)).toBeInTheDocument();
    expect(parts.filter(([name]) => name === 'sellerId')).toEqual([
      ['sellerId', SELLER],
      ['sellerId', SELLER],
    ]);
    expect(posted('/attachments').map((c) => c.key)).toEqual([
      expect.stringMatching(/^[0-9a-f-]{36}$/),
      expect.stringMatching(/^[0-9a-f-]{36}$/),
    ]);
    expect(within(tile('two.pdf')).getByText('PDF')).toBeInTheDocument();
    await user.click(confirmPacking());
    await screen.findByText('FO-00000201 is packed.');
    expect(json(posted('/pack')[0]).attachmentIds).toEqual(['a-1', 'a-2']);
  });

  it('shows a picture large and releases its object URLs', async () => {
    const { user } = await openPack();
    await add(user, photo('one.jpg'));
    await uploadedTile('one.jpg');
    await user.click(button('Open one.jpg'));
    const dialog = await screen.findByRole('dialog', { name: 'one.jpg' });
    expect(within(dialog).getByRole('img', { name: 'one.jpg' })).toHaveAttribute(
      'src',
      expect.stringContaining('blob:'),
    );
    await user.click(within(dialog).getByRole('button', { name: 'Close' }));
    await user.click(button('Remove one.jpg'));
    await waitFor(() => expect(revoked.mock.calls.length).toBe(created.mock.calls.length));
    await waitFor(() => expect(deleted()).toEqual(['/api/v1/attachments/a-1']));
    expect(screen.queryByRole('listitem')).not.toBeInTheDocument();
  });

  it('refuses files before the upload, and more than ten', async () => {
    const { user } = await openPack();
    await add(user, photo('big.jpg', 'image/jpeg', MAX_BYTES + 1), photo('x.svg', 'image/svg+xml'));
    const refused = screen.getByRole('alert', { name: 'Not added' });
    expect(refused).toHaveTextContent('big.jpg: the file has 10.1 MiB');
    expect(refused).toHaveTextContent('x.svg: only JPEG');
    expect(posted('/attachments')).toHaveLength(0);

    await add(user, ...Array.from({ length: 12 }, (_, i) => photo(`p${i}.jpg`)));
    expect(screen.getByRole('alert', { name: 'Not added' })).toHaveTextContent(
      'At most 10 files: 2 files were not added.',
    );
    await waitFor(() => expect(posted('/attachments')).toHaveLength(10));
    expect(button('Add files: Packing photos')).toBeDisabled();
  });

  it('waits for a running upload, and cancels it', async () => {
    respond = (call) =>
      call.path === '/api/v1/attachments' ? new Promise<never>(() => {}) : undefined;
    const { user } = await openPack();
    await add(user, photo('slow.jpg'));
    await user.click(confirmPacking());
    expect(screen.getByText(/Wait until the files are uploaded/)).toBeInTheDocument();
    expect(posted('/pack')).toHaveLength(0);
    await user.click(button('Cancel slow.jpg'));
    expect(posted('/attachments')[0]?.signal.aborted).toBe(true);
    expect(screen.queryByText(/Wait until the files/)).not.toBeInTheDocument();
    await user.click(confirmPacking());
    await screen.findByText('FO-00000201 is packed.');
    expect(json(posted('/pack')[0])).not.toHaveProperty('attachmentIds');
  });

  it('retries a failed file with the same key and blocks the packing until then', async () => {
    let fail = true;
    respond = (call) => {
      if (call.path !== '/api/v1/attachments' || !fail) return undefined;
      fail = false;
      return problem(503, 'SERVICE_UNAVAILABLE');
    };
    const { user } = await openPack();
    await add(user, photo('one.jpg'));
    expect(await screen.findByText(/temporarily unavailable/)).toBeInTheDocument();
    await user.click(confirmPacking());
    expect(screen.getByText(/Retry or remove the files/)).toBeInTheDocument();
    expect(posted('/pack')).toHaveLength(0);
    await user.click(button('Retry one.jpg'));
    await uploadedTile('one.jpg');
    const keys = posted('/attachments').map((c) => c.key);
    expect(keys).toEqual([keys[0], keys[0]]);
  });

  it.each([
    [413, 'FILE_TOO_LARGE', 'The file is too large: the limit is 10 MiB.'],
    [415, 'UNSUPPORTED_MEDIA_TYPE', 'This file type is not allowed.'],
    [422, 'SELLER_ID_REQUIRED', 'Select a seller.'],
  ])('words the answer %i for the file, without a retry', async (status, code, text) => {
    respond = (call) => (call.path === '/api/v1/attachments' ? problem(status, code) : undefined);
    const { user } = await openPack();
    await add(user, photo('one.jpg'));
    expect(await within(tile('one.jpg')).findByRole('alert')).toHaveTextContent(text);
    expect(screen.queryByRole('button', { name: 'Retry one.jpg' })).not.toBeInTheDocument();
    await user.click(button('Remove one.jpg'));
    expect(deleted()).toEqual([]);
  });

  it('tells when a removed file could not be deleted', async () => {
    respond = (call) =>
      call.method === 'DELETE' ? problem(503, 'SERVICE_UNAVAILABLE') : undefined;
    const { user } = await openPack();
    await add(user, photo('one.jpg'));
    await uploadedTile('one.jpg');
    await user.click(button('Remove one.jpg'));
    expect(
      await screen.findByText(/one.jpg is not attached, but could not be deleted now/),
    ).toBeInTheDocument();
  });

  it('marks the photo the server refuses and records without it', async () => {
    let refuse = true;
    respond = (call) => {
      if (call.method === 'DELETE') return problem(404, 'RESOURCE_NOT_FOUND');
      if (!call.path.endsWith('/pack') || !refuse) return undefined;
      refuse = false;
      return problem(422, 'INVALID_ATTACHMENT', [
        { field: 'attachmentIds[1]', message: 'does not exist' },
      ]);
    };
    const { user } = await openPack();
    await add(user, photo('one.jpg'), photo('two.jpg'));
    await uploadedTile('one.jpg');
    await uploadedTile('two.jpg');
    await user.click(confirmPacking());
    expect(
      await screen.findByRole('alert', { name: 'The packing was not recorded' }),
    ).toHaveTextContent('An attachment is invalid or no longer available.');
    expect(within(tile('two.jpg')).getByRole('alert')).toHaveTextContent('not available any more');
    expect(within(tile('one.jpg')).queryByRole('alert')).not.toBeInTheDocument();
    await user.click(confirmPacking());
    expect(screen.getByText('Remove the files that cannot be used any more.')).toBeInTheDocument();
    expect(posted('/pack')).toHaveLength(1);
    await user.click(button('Remove two.jpg'));
    await user.click(confirmPacking());
    await screen.findByText('FO-00000201 is packed.');
    expect(json(posted('/pack')[1]).attachmentIds).toEqual(['a-1']);
    expect(screen.queryByText(/could not be deleted/)).not.toBeInTheDocument();
  });

  it('keeps the files of an unanswered packing: sent again, and never deleted', async () => {
    respond = (call) => {
      if (call.path.endsWith('/pack')) throw new TypeError('offline');
      return undefined;
    };
    const { user } = await openPack();
    await add(user, photo('one.jpg'));
    await uploadedTile('one.jpg');
    await user.click(confirmPacking());
    await user.click(await screen.findByRole('button', { name: 'Send again' }));
    await waitFor(() => expect(posted('/pack')).toHaveLength(2));
    expect(posted('/pack')[1]?.key).toBe(posted('/pack')[0]?.key);
    expect(posted('/pack')[1]?.body).toBe(posted('/pack')[0]?.body);
    // it may be recorded: the file is only taken off the form
    await user.click(await screen.findByRole('button', { name: 'Change my entries' }));
    await user.click(button('Remove one.jpg'));
    expect(screen.queryByRole('listitem')).not.toBeInTheDocument();
    expect(deleted()).toEqual([]);
  });

  it('asks before uploaded photos are left behind', async () => {
    const { user } = open(`/warehouse/orders/${ORDER_ID}/pack`);
    await screen.findByRole('heading', { name: 'Pack FO-00000201' });
    await add(user, photo('one.jpg'));
    await uploadedTile('one.jpg');
    await user.click(screen.getByRole('link', { name: 'Back to the order' }));
    expect(
      await screen.findByRole('dialog', { name: 'Discard your changes?' }),
    ).toBeInTheDocument();
  });

  it('offers the camera on the warehouse screens', async () => {
    const { user } = await openPack();
    const camera = screen
      .getByRole('group', { name: 'Packing photos' })
      .querySelector<HTMLInputElement>('input[capture="environment"]');
    expect(camera).toHaveAttribute('accept', 'image/jpeg');
    expect(fileInput('Packing photos')).not.toHaveAttribute('capture');
    await user.upload(camera as HTMLInputElement, photo('image.jpg'));
    await uploadedTile('image.jpg');
    await user.upload(camera as HTMLInputElement, photo('image.jpg'));
    await uploadedTile('image.jpg (2)');
    expect(button('Remove image.jpg (2)')).toBeInTheDocument();
  });
});

describe('inspection photos (UC-INBOUND-009)', () => {
  async function openInspection() {
    const view = open(`/warehouse/inbound-shipments/${SHIPMENT_ID}/inspect`);
    for (const name of ['Line 1: MUG-1 - Coffee Mug', 'Line 2: CAM-1 - Camera']) {
      const line = await screen.findByRole('group', { name });
      await view.user.type(within(line).getByRole('textbox', { name: /^Accepted/ }), '3');
    }
    return view;
  }

  it('sends the photos with their line and marks the one the server refuses', async () => {
    respond = (call) =>
      call.path.endsWith('/inspect')
        ? problem(422, 'INVALID_ATTACHMENT', [
            { field: 'lines[1].attachmentIds[0]', message: 'does not exist' },
          ])
        : undefined;
    const { user } = await openInspection();
    await user.upload(fileInput('Photos of line 2'), [photo('camera.jpg')]);
    await uploadedTile('camera.jpg');
    await user.click(button('Confirm inspection'));
    const alert = await screen.findByRole('alert', { name: 'The inspection was not recorded' });
    expect(alert).toHaveTextContent('Check line 2 (CAM-1).');
    expect(within(tile('camera.jpg')).getByRole('alert')).toHaveTextContent('not available');
    const lines = json(posted('/inspect')[0]).lines as Record<string, unknown>[];
    expect(lines[0]).not.toHaveProperty('attachmentIds');
    expect(lines[1]?.attachmentIds).toEqual(['a-1']);
  });

  it('does not send while a photo is still uploading', async () => {
    respond = (call) =>
      call.path === '/api/v1/attachments' ? new Promise<never>(() => {}) : undefined;
    const { user } = await openInspection();
    await user.upload(fileInput('Photos of line 1'), [photo('slow.jpg')]);
    await user.click(button('Confirm inspection'));
    expect(screen.getByRole('alert', { name: 'The photos are not ready' })).toHaveTextContent(
      'Wait until the files are uploaded',
    );
    expect(posted('/inspect')).toHaveLength(0);
  });
});

describe('the photos a seller sees (UC-ATTACHMENT-002)', () => {
  const files: Reply['body'][] = [
    metadata('photo-1'),
    metadata('scan-2', 'application/pdf', 'scan\u202E.html'),
  ];

  const served = (call: Call): Reply | undefined => {
    if (call.path === `/api/v1/fulfillment-orders/${ORDER_ID}`) return { body: SELLER_ORDER };
    const [, id, content] = /attachments\/([^/]+)(\/content)?$/.exec(call.path) ?? [];
    const file = files.find((f) => (f as { id: string }).id === id);
    if (!file) return problem(404, 'RESOURCE_NOT_FOUND');
    const type = (file as { contentType: string }).contentType;
    return content ? { type } : { body: file };
  };

  it('shows packing photos with the role of the uploader, and saves a PDF', async () => {
    respond = served;
    const saved: string[] = [];
    vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(function (
      this: HTMLAnchorElement,
    ) {
      if (this.download) saved.push(this.download);
    });
    const { user } = open(`/seller/orders/${ORDER_ID}`, ['SELLER']);
    await user.click(await screen.findByRole('button', { name: 'Open photo-1.jpg' }));
    const dialog = await screen.findByRole('dialog', { name: 'photo-1.jpg' });
    await user.click(within(dialog).getByRole('button', { name: 'Download' }));
    await user.click(within(dialog).getByRole('button', { name: 'Close' }));
    expect(within(tile('photo-1.jpg')).getByText('Uploaded by: Warehouse worker')).toBeVisible();
    expect(screen.queryByText(/Take photo|Add files|Remove/)).not.toBeInTheDocument();
    // the PDF is only read when asked for
    expect(calls.some((c) => c.path.endsWith('scan-2/content'))).toBe(false);
    await user.click(await screen.findByRole('button', { name: 'Download scan.html' }));
    await waitFor(() => expect(saved).toEqual(['photo-1.jpg', 'scan.html.pdf']));
    expect(await screen.findByText(/File 3: This file is not available./)).toBeInTheDocument();
  });

  it('never shows content that is not a picture', async () => {
    respond = (call) =>
      call.path.endsWith('photo-1/content') ? { type: 'text/html' } : served(call);
    open(`/seller/orders/${ORDER_ID}`, ['SELLER']);
    expect(await screen.findByText('No preview')).toBeInTheDocument();
    expect(screen.queryByRole('img')).not.toBeInTheDocument();
    expect(created).not.toHaveBeenCalled();
  });

  it('shows inspection photos in the shipment detail', async () => {
    const shipment: Shipment = {
      id: SHIPMENT_ID,
      shipmentNumber: 'IN-000101',
      status: 'INSPECTED',
      shipTo: RECEIVED.shipTo,
      packages: [],
      createdAt: '2026-12-01T10:00:00.000Z',
      version: 3,
      lines: [
        {
          id: 'l-1',
          lineNo: 1,
          productId: 'p-1',
          sku: 'MUG-1',
          productName: 'Coffee Mug',
          trackingMode: 'QUANTITY',
          expectedQuantity: 3,
          receivedQuantity: 3,
          acceptedQuantity: 3,
          rejectedQuantity: 0,
          putAwayQuantity: 0,
          rejections: [],
          attachmentIds: ['photo-1'],
          units: [],
        },
      ],
    };
    respond = (call) =>
      call.path === `/api/v1/inbound-shipments/${SHIPMENT_ID}` ? { body: shipment } : served(call);
    open(`/seller/inbound-shipments/${SHIPMENT_ID}`, ['SELLER']);
    const photos = await screen.findByRole('list', {
      name: 'Photos, Line 1: MUG-1 - Coffee Mug',
    });
    expect(await within(photos).findByRole('button', { name: 'Open photo-1.jpg' })).toBeVisible();
  });
});
