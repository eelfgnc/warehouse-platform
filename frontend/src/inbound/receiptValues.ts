import { countDifference } from './labels';
import type { PackageFlag, ReceiptInput, StaffShipment } from './types';

/** A number field: empty until typed; text that is no usable number stays text. */
type Count = number | string;

export interface ReceiptValues {
  lines: { lineId: string; receivedQuantity: Count }[];
  packagesReceivedCount: Count;
  packages: { packageId: string; flags: PackageFlag[] }[];
}

// TL-12 and ADR-0018; the server validates them again
const MAX_QUANTITY = 100_000;
const MAX_SERIALIZED = 2_000;
const MAX_PACKAGE_COUNT = 2_147_483_647;

/** The whole number of a field, or undefined if it holds none. */
export function toCount(value: Count): number | undefined {
  if (typeof value === 'string' && !/^\d+$/.test(value)) return undefined;
  const number = Number(value);
  return Number.isInteger(number) && number >= 0 ? number : undefined;
}

export const emptyReceipt = (shipment: StaffShipment): ReceiptValues => ({
  // no prefill: the worker counts, the expected quantity must not be confirmed by accident
  lines: shipment.lines.map((line) => ({ lineId: line.id, receivedQuantity: '' })),
  packagesReceivedCount: '',
  packages: shipment.packages.map((p) => ({ packageId: p.id, flags: [] })),
});

function checkCount(value: Count, max: number, tooMany: string): string | null {
  if (value === '') return 'Enter the count (0 if nothing arrived)';
  const count = toCount(value);
  if (count === undefined) return 'Enter a whole number';
  return count > max ? tooMany : null;
}

export const receiptValidation = (shipment: StaffShipment) => ({
  lines: {
    receivedQuantity: (value: Count, _values: ReceiptValues, path: string) => {
      const line = shipment.lines[Number(path.split('.')[1])];
      const serialized = line?.trackingMode === 'SERIALIZED';
      const max = serialized ? MAX_SERIALIZED : MAX_QUANTITY;
      return checkCount(
        value,
        max,
        `At most ${max.toLocaleString('en-US')}${serialized ? ' serialized units' : ''}`,
      );
    },
  },
  packagesReceivedCount: (value: Count) =>
    checkCount(value, MAX_PACKAGE_COUNT, 'This number is too large'),
});

/** Only for validated values. */
export function toReceipt(values: ReceiptValues, version: number): ReceiptInput {
  return {
    version,
    lines: values.lines.map((line) => ({
      lineId: line.lineId,
      receivedQuantity: Number(line.receivedQuantity),
    })),
    packagesReceivedCount: Number(values.packagesReceivedCount),
    packageFlags: values.packages.filter((p) => p.flags.length > 0),
  };
}

export function lineDifference(expected: number, received: Count): string | undefined {
  return countDifference(expected, toCount(received));
}
