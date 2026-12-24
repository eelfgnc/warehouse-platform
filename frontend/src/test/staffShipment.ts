import type { StaffShipment } from '../inbound/types';

/** The staff view of one shipment, shared by the tests of the staff screens. */
export const ID = '0198c0de-0000-7000-8000-000000000101';
export const SELLER = '0198c0de-0000-7000-8000-000000000201';
export const WH = '0198c0de-0000-7000-8000-000000000301';

export const SHIPMENT: StaffShipment = {
  id: ID,
  shipmentNumber: 'IN-000101',
  sellerId: SELLER,
  warehouseId: WH,
  warehouseCode: 'WH1',
  warehouseName: 'Main',
  status: 'SUBMITTED',
  expectedArrivalDate: '2026-12-28',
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
      putAwayQuantity: 0,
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
      putAwayQuantity: 0,
      rejections: [],
      attachmentIds: [],
      units: [],
    },
  ],
  putAways: [],
  packages: [
    { id: 'k-1', packageNo: 1, carrier: 'UPS', trackingNumber: '1Z999', receiptFlags: [] },
    { id: 'k-2', packageNo: 2, receiptFlags: [] },
  ],
  createdAt: '2026-12-01T10:00:00.000Z',
  submittedAt: '2026-12-02T10:00:00.000Z',
  version: 1,
};

export const RECEIVED: StaffShipment = {
  ...SHIPMENT,
  status: 'RECEIVED',
  version: 2,
  receivedAt: '2026-12-24T09:00:00.000Z',
  receivedByUserId: 'u-7',
  hasDiscrepancy: true,
  packagesReceivedCount: 1,
  lines: SHIPMENT.lines.map((line) => ({ ...line, receivedQuantity: 3 })),
};
