import { isIsoDate } from '../lists/dateRange';
import type { Shipment, ShipmentInput, ShipmentLine } from './types';

// The limits of UC-INBOUND-001 (TL-12, BR-7).
export const MAX_LINES = 100;
export const MAX_PACKAGES = 50;
const MAX_QUANTITY = 100_000;
const MAX_SERIALIZED_QUANTITY = 2_000;
const MAX_TEXT = 100;

export interface LineValues extends Pick<
  ShipmentLine,
  'productId' | 'sku' | 'productName' | 'trackingMode'
> {
  /** Identifies the row while the form is open; not sent. */
  key: string;
  expectedQuantity: number | string;
}

export interface PackageValues {
  key: string;
  carrier: string;
  trackingNumber: string;
}

export interface ShipmentValues {
  lines: LineValues[];
  packages: PackageValues[];
  /** `YYYY-MM-DD`, or empty. */
  expectedArrivalDate: string;
}

export const newPackage = (): PackageValues => ({
  key: crypto.randomUUID(),
  carrier: '',
  trackingNumber: '',
});

export function toValues(shipment?: Shipment): ShipmentValues {
  return {
    lines: (shipment?.lines ?? []).map((line) => ({
      key: line.id,
      productId: line.productId,
      sku: line.sku,
      productName: line.productName,
      trackingMode: line.trackingMode,
      expectedQuantity: line.expectedQuantity,
    })),
    packages: (shipment?.packages ?? []).map((p) => ({
      key: p.id,
      carrier: p.carrier ?? '',
      trackingNumber: p.trackingNumber ?? '',
    })),
    expectedArrivalDate: shipment?.expectedArrivalDate ?? '',
  };
}

export function toInput(values: ShipmentValues): ShipmentInput {
  return {
    lines: values.lines.map((line) => ({
      productId: line.productId,
      expectedQuantity: Number(line.expectedQuantity),
    })),
    packages: values.packages.map((p) => ({
      carrier: p.carrier.trim() || undefined,
      trackingNumber: p.trackingNumber.trim() || undefined,
    })),
    expectedArrivalDate: values.expectedArrivalDate || undefined,
  };
}

const shortText = (value: string) =>
  value.trim().length > MAX_TEXT ? `At most ${MAX_TEXT} characters` : null;

/** Whether the date is today or later is decided by the server: "today" is the receiving side's date. */
export const validation = {
  lines: {
    expectedQuantity: (value: number | string, values: ShipmentValues, path: string) => {
      // first: the input reports a number beyond the safe integers as text
      if (Number(value) > MAX_QUANTITY) return `At most ${MAX_QUANTITY.toLocaleString('en-US')}`;
      if (typeof value !== 'number' || !Number.isInteger(value) || value < 1) {
        return 'Enter a whole number of at least 1';
      }
      const line = values.lines[Number(path.split('.')[1])];
      return line?.trackingMode === 'SERIALIZED' && value > MAX_SERIALIZED_QUANTITY
        ? `At most ${MAX_SERIALIZED_QUANTITY.toLocaleString('en-US')} for a serialized product`
        : null;
    },
  },
  packages: { carrier: shortText, trackingNumber: shortText },
  expectedArrivalDate: (value: string) =>
    value === '' || isIsoDate(value) ? null : 'Enter a valid date',
};

export const FIELDS = [
  'lines',
  'lines.*.productId',
  'lines.*.expectedQuantity',
  'packages',
  'packages.*.carrier',
  'packages.*.trackingNumber',
  'expectedArrivalDate',
];
