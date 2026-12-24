import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { useAuth } from 'react-oidc-context';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { AppRoutes } from '../routes';
import { fakeAuth } from '../test/auth';
import { renderWithProviders } from '../test/render';
import type { Shipment, ShipmentSummary } from './types';

vi.mock('react-oidc-context', () => ({ useAuth: vi.fn(), hasAuthParams: () => false }));

const ID = '0198c0de-0000-7000-8000-000000000101';
const LIST = '/api/v1/inbound-shipments';

const SUMMARY: ShipmentSummary = {
  id: ID,
  shipmentNumber: 'IN-000101',
  status: 'COMPLETED',
  expectedArrivalDate: '2026-12-10',
  lineCount: 2,
  totalExpectedQuantity: 1500,
  hasDiscrepancy: true,
  createdAt: '2026-12-01T10:00:00.000Z',
  submittedAt: '2026-12-02T10:00:00.000Z',
  completedAt: '2026-12-12T10:00:00.000Z',
  version: 4,
};

const SHIPMENT: Shipment = {
  id: ID,
  shipmentNumber: 'IN-000101',
  status: 'COMPLETED',
  expectedArrivalDate: '2026-12-10',
  shipTo: { line1: '1 Dock Road', city: 'Ankara', postalCode: '06000', country: 'TR' },
  lines: [
    {
      id: 'l-1',
      lineNo: 1,
      productId: 'p-1',
      sku: 'MUG-1',
      productName: 'Coffee Mug',
      trackingMode: 'QUANTITY',
      expectedQuantity: 100,
      receivedQuantity: 97,
      acceptedQuantity: 95,
      rejectedQuantity: 2,
      putAwayQuantity: 90,
      rejections: [],
      attachmentIds: [],
      units: [],
    },
    {
      id: 'l-2',
      lineNo: 2,
      productId: 'p-2',
      sku: 'CAM-1',
      productName: 'Camera',
      trackingMode: 'SERIALIZED',
      expectedQuantity: 5,
      receivedQuantity: 6,
      acceptedQuantity: 6,
      rejectedQuantity: 0,
      putAwayQuantity: 6,
      rejections: [],
      attachmentIds: [],
      units: [],
    },
  ],
  packages: [
    { id: 'k-1', packageNo: 1, carrier: 'UPS', trackingNumber: '1Z999', receiptFlags: [] },
    { id: 'k-2', packageNo: 2, receiptFlags: ['NOT_ARRIVED', 'DAMAGED_PACKAGING'] },
  ],
  packagesReceivedCount: 1,
  hasDiscrepancy: true,
  createdAt: '2026-12-01T10:00:00.000Z',
  submittedAt: '2026-12-02T10:00:00.000Z',
  receivedAt: '2026-12-10T10:00:00.000Z',
  inspectedAt: '2026-12-11T10:00:00.000Z',
  completedAt: '2026-12-12T10:00:00.000Z',
  version: 4,
};

const DRAFT: Shipment = {
  id: ID,
  shipmentNumber: 'IN-000102',
  status: 'DRAFT',
  shipTo: SHIPMENT.shipTo,
  lines: [],
  packages: [],
  createdAt: '2026-12-01T10:00:00.000Z',
  version: 0,
};

type Reply = { status?: number; body?: unknown };
const requests: URL[] = [];
let respond: (url: URL) => Reply;

const page = (content: ShipmentSummary[]): Reply => ({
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
const problem = (status: number, code: string): Reply => ({
  status,
  body: { status, code, title: code, correlationId: 'c-1' },
});
const lastList = () => requests.filter((u) => u.pathname === LIST).at(-1)?.searchParams;

function open(path: string, roles: string[] = ['SELLER']) {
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
  requests.length = 0;
  respond = (url) => (url.pathname === LIST ? page([SUMMARY]) : { body: SHIPMENT });
  vi.stubGlobal('fetch', async (request: Request) => {
    const url = new URL(request.url);
    requests.push(url);
    const reply = respond(url);
    return new Response(JSON.stringify(reply.body), {
      status: reply.status ?? 200,
      headers: { 'Content-Type': 'application/json' },
    });
  });
});

describe('inbound shipment list (UC-INBOUND-006)', () => {
  it('shows the shipments with the default sort and marks count differences', async () => {
    open('/seller/inbound-shipments');
    expect(await screen.findByRole('link', { name: 'IN-000101' })).toHaveAttribute(
      'href',
      `/seller/inbound-shipments/${ID}`,
    );
    expect(screen.getByText('Completed', { selector: '.mantine-Badge-label' })).toBeInTheDocument();
    expect(screen.getByText('Count difference')).toBeInTheDocument();
    expect(screen.getByText('Dec 10, 2026')).toBeInTheDocument();
    expect(screen.getByText('1,500')).toBeInTheDocument();
    expect(lastList()?.getAll('sort')).toEqual(['createdAt,desc']);
  });

  it('sends the status (repeatable), number and date filters, and clears them', async () => {
    respond = (url) => page(url.searchParams.has('q') ? [] : [SUMMARY]);
    open(
      '/seller/inbound-shipments?status=DRAFT&status=SUBMITTED&status=NOPE&createdFrom=2026-12-01&createdTo=2026-12-05',
    );
    await screen.findByRole('link', { name: 'IN-000101' });
    expect(lastList()?.getAll('status')).toEqual(['DRAFT', 'SUBMITTED']);
    expect(lastList()?.get('createdFrom')).toBe(new Date(2026, 11, 1).toISOString());
    // exclusive end: the start of the following day
    expect(lastList()?.get('createdTo')).toBe(new Date(2026, 11, 6).toISOString());

    await userEvent.click(screen.getByRole('combobox', { name: 'Status' }));
    await userEvent.click(await screen.findByText('Cancelled', { selector: '[role="option"] *' }));
    await waitFor(() =>
      expect(lastList()?.getAll('status')).toEqual(['DRAFT', 'SUBMITTED', 'CANCELLED']),
    );

    await userEvent.type(screen.getByLabelText('Search'), 'IN-0009{Enter}');
    expect(await screen.findByText('No shipments match the filters')).toBeInTheDocument();
    expect(lastList()?.get('q')).toBe('IN-0009');

    await userEvent.click(screen.getByRole('button', { name: 'Clear filters' }));
    expect(await screen.findByRole('link', { name: 'IN-000101' })).toBeInTheDocument();
    expect(lastList()?.has('status')).toBe(false);
    expect(lastList()?.has('createdFrom')).toBe(false);
  });

  it('shows the empty state and links the screen from the seller area', async () => {
    respond = () => page([]);
    open('/seller');
    const links = await screen.findAllByRole('link', { name: 'Inbound shipments' });
    await userEvent.click(links.at(-1) as HTMLElement);
    expect(await screen.findByText('No inbound shipments yet')).toBeInTheDocument();
  });

  it('shows a friendly error with a retry', async () => {
    respond = () => problem(503, 'SERVICE_UNAVAILABLE');
    open('/seller/inbound-shipments');
    expect(await screen.findByRole('alert')).toHaveTextContent('temporarily unavailable');
    respond = () => page([SUMMARY]);
    await userEvent.click(screen.getByRole('button', { name: 'Try again' }));
    expect(await screen.findByRole('link', { name: 'IN-000101' })).toBeInTheDocument();
  });

  it('is not open to warehouse staff', async () => {
    open('/seller/inbound-shipments', ['WAREHOUSE_WORKER']);
    expect(await screen.findByRole('heading', { name: /access|forbidden|allowed/i })).toBeVisible();
    expect(requests).toHaveLength(0);
  });
});

describe('inbound shipment detail (UC-INBOUND-006)', () => {
  const detail = `/seller/inbound-shipments/${ID}`;
  const rowOf = (text: string) => screen.getByText(text).closest('tr') as HTMLTableRowElement;
  const cells = (text: string) =>
    within(rowOf(text))
      .getAllByRole('cell')
      .map((c) => c.textContent);

  it('shows ship-to, the quantities per line and highlights count differences', async () => {
    open(detail);
    expect(await screen.findByRole('heading', { name: 'IN-000101' })).toBeInTheDocument();
    expect(screen.getByText('1 Dock Road, 06000 Ankara, TR')).toBeInTheDocument();
    expect(screen.getByRole('alert')).toHaveTextContent('differs from the expected quantity');
    expect(cells('MUG-1')).toEqual([
      '1',
      'MUG-1',
      'Coffee Mug',
      'Quantity',
      '100',
      '973 short',
      '95',
      '2',
      '90',
    ]);
    expect(cells('CAM-1')[5]).toBe('61 extra');
    expect(rowOf('MUG-1').getAttribute('style')).toContain('orange');
  });

  it('shows the rejection reasons with notes and the units of each line', async () => {
    const [mug, camera] = SHIPMENT.lines as [Shipment['lines'][number], Shipment['lines'][number]];
    respond = () => ({
      body: {
        ...SHIPMENT,
        lines: [
          {
            ...mug,
            rejections: [
              { reasonCode: 'DAMAGED', quantity: 1 },
              { reasonCode: 'OTHER', quantity: 1, note: 'Glaze is cracked' },
            ],
          },
          {
            ...camera,
            units: [
              { barcode: 'IU0000000001', manufacturerSerial: 'SN-1', outcome: 'ACCEPTED' },
              { barcode: 'IU0000000002', outcome: 'REJECTED', reasonCode: 'DEFECTIVE' },
            ],
          },
        ],
      } satisfies Shipment,
    });
    open(detail);
    const rows = async (name: string) =>
      within(await screen.findByRole('table', { name }))
        .getAllByRole('row')
        .slice(1)
        .map((row) =>
          within(row)
            .getAllByRole('cell')
            .map((c) => c.textContent),
        );
    expect(await rows('Rejection reasons, Line 1: MUG-1 - Coffee Mug')).toEqual([
      ['Damaged', '1', '-'],
      ['Other', '1', 'Glaze is cracked'],
    ]);
    expect(await rows('Units, Line 2: CAM-1 - Camera')).toEqual([
      ['IU0000000001', 'SN-1', 'Accepted', '-'],
      ['IU0000000002', '-', 'Rejected', 'Defective'],
    ]);
    expect(screen.queryByRole('table', { name: /^Units, Line 1/ })).not.toBeInTheDocument();
    expect(screen.queryByRole('table', { name: /^Rejection reasons, Line 2/ })).toBeNull();
    expect(screen.queryByRole('button', { name: /page/i })).not.toBeInTheDocument();
  });

  it('shows many units in pages', async () => {
    const camera = SHIPMENT.lines[1] as Shipment['lines'][number];
    const units = Array.from({ length: 21 }, (_, i) => ({
      barcode: `IU${String(i + 1).padStart(10, '0')}`,
      outcome: 'ACCEPTED' as const,
    }));
    respond = () => ({ body: { ...SHIPMENT, lines: [{ ...camera, units }] } });
    open(detail);
    expect(await screen.findByText('21 units')).toBeInTheDocument();
    expect(screen.getByText('IU0000000020')).toBeInTheDocument();
    expect(screen.queryByText('IU0000000021')).not.toBeInTheDocument();
    await userEvent.click(screen.getByRole('button', { name: 'Page 2, Line 2: CAM-1 - Camera' }));
    expect(screen.getByText('IU0000000021')).toBeInTheDocument();
    expect(screen.queryByText('IU0000000001')).not.toBeInTheDocument();
  });

  it('shows no inspection result before the inspection', async () => {
    open(detail);
    await screen.findByText('1Z999');
    expect(screen.queryByRole('heading', { name: 'Inspection result' })).not.toBeInTheDocument();
  });

  it('shows the packages with their receipt flags', async () => {
    open(detail);
    await screen.findByText('1Z999');
    expect(screen.getByText('Packages received: 1 (announced: 2)')).toBeInTheDocument();
    expect(screen.getByText('Not arrived')).toBeInTheDocument();
    expect(screen.getByText('Damaged packaging')).toBeInTheDocument();
  });

  it('shows a draft without receipt data', async () => {
    respond = () => ({ body: DRAFT });
    open(detail);
    expect(await screen.findByText('No products on this shipment yet.')).toBeInTheDocument();
    expect(screen.getByText('No packages on this shipment yet.')).toBeInTheDocument();
    expect(screen.queryByRole('alert')).not.toBeInTheDocument();
    expect(screen.queryByText(/Packages received/)).not.toBeInTheDocument();
    expect(screen.queryByText('Submitted')).not.toBeInTheDocument();
  });

  it('shows no difference and no stored quantity before receipt', async () => {
    const line: Shipment['lines'][number] = {
      id: 'l-1',
      lineNo: 1,
      productId: 'p-1',
      sku: 'MUG-1',
      productName: 'Coffee Mug',
      trackingMode: 'QUANTITY',
      expectedQuantity: 100,
      putAwayQuantity: 0,
      rejections: [],
      attachmentIds: [],
      units: [],
    };
    respond = () => ({
      body: { ...DRAFT, status: 'SUBMITTED', lines: [line] } satisfies Shipment,
    });
    open(detail);
    await screen.findByText('MUG-1');
    expect(cells('MUG-1').slice(4)).toEqual(['100', '-', '-', '-', '-']);
    expect(screen.queryByText(/short|extra/)).not.toBeInTheDocument();
  });

  it('shows both kinds of cancellation reason', async () => {
    respond = () => ({
      body: {
        ...DRAFT,
        status: 'CANCELLED',
        cancelledAt: '2026-12-03T10:00:00.000Z',
        cancelReasonCode: 'DAMAGED_IN_TRANSIT',
        cancelReason: 'Sent by mistake',
      } satisfies Shipment,
    });
    open(detail);
    expect(await screen.findByText('Damaged in transit')).toBeInTheDocument();
    expect(screen.getByText('Sent by mistake')).toBeInTheDocument();
  });

  it("answers an unknown or another seller's shipment with not found", async () => {
    respond = () => problem(404, 'RESOURCE_NOT_FOUND');
    open(detail);
    expect(await screen.findByRole('alert')).toHaveTextContent('could not find');
    expect(screen.getByRole('link', { name: 'Back to inbound shipments' })).toHaveAttribute(
      'href',
      '/seller/inbound-shipments',
    );
  });
});
