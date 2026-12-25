import { mapProblemErrors, toFormPath } from '../api/problemForm';
import { ApiError } from '../api/problem';
import type { PickAllocation, PickInput, StaffOrder } from './staffTypes';

export interface LineEntry {
  /** By quantity: what the worker says was taken, as typed. */
  quantity: string;
  /** Serialized products: the scanned units, in the order of scanning. */
  barcodes: string[];
}

export interface PickValues {
  /** By allocation ID, so a fresh read of the order keeps what was entered. */
  lines: Record<string, LineEntry>;
  /** Typed or scanned, but not yet taken over. */
  scan: string;
}

export const emptyEntry = (): LineEntry => ({ quantity: '', barcodes: [] });

export const emptyPick = (order: StaffOrder): PickValues => ({
  lines: Object.fromEntries(order.pickList.map((a) => [a.allocationId, emptyEntry()])),
  scan: '',
});

export const isSerialized = (allocation: PickAllocation) => allocation.units.length > 0;

/** The order in which the worker walks: by location code, numbers counted as numbers. */
export const byLocation = (pickList: readonly PickAllocation[]) =>
  [...pickList].sort(
    (a, b) =>
      a.locationCode.localeCompare(b.locationCode, 'en', { numeric: true }) ||
      a.sku.localeCompare(b.sku),
  );

/** "A-2 CAM-1", how a line is called in messages. */
export const lineName = (allocation: PickAllocation) =>
  `${allocation.locationCode} ${allocation.sku}`;

export const hasEntries = (values: PickValues) =>
  values.scan.trim() !== '' ||
  Object.values(values.lines).some((l) => l.quantity !== '' || l.barcodes.length > 0);

/** A quantity has at most six digits (TL-12); anything longer or with letters is a barcode. */
export const isQuantity = (text: string) => /^\d{1,6}$/.test(text.trim());

export function quantityProblem(allocation: PickAllocation, text: string): string | undefined {
  const required = allocation.quantity.toLocaleString('en-US');
  if (text.trim() === '') return `Enter the quantity you took (${required} to pick)`;
  if (!isQuantity(text)) return 'Enter the quantity as a number';
  if (Number(text) !== allocation.quantity) {
    return `Exactly ${required} must be picked. There is no partial pick.`;
  }
  return undefined;
}

export const isComplete = (allocation: PickAllocation, entry: LineEntry) =>
  isSerialized(allocation)
    ? allocation.units.every((unit) => entry.barcodes.includes(unit.barcode))
    : quantityProblem(allocation, entry.quantity) === undefined;

/** The rules of UC-FULFILLMENT-010 BR-2; the server checks them again. */
export const pickValidation = (pickList: readonly PickAllocation[]) => (values: PickValues) => {
  const errors: Record<string, string> = {};
  for (const allocation of pickList) {
    const id = allocation.allocationId;
    const entry = values.lines[id] ?? emptyEntry();
    if (isSerialized(allocation)) {
      const missing = allocation.units.filter((u) => !entry.barcodes.includes(u.barcode)).length;
      if (missing > 0) {
        errors[`lines.${id}.barcodes`] =
          `${missing.toLocaleString('en-US')} of ${allocation.units.length.toLocaleString('en-US')} units not scanned yet`;
      }
    } else {
      const problem = quantityProblem(allocation, entry.quantity);
      if (problem) errors[`lines.${id}.quantity`] = problem;
    }
  }
  if (values.scan.trim()) errors.scan = 'Press Enter to take this barcode, or clear the field';
  return errors;
};

export function toPickInput(values: PickValues, order: StaffOrder): PickInput {
  return {
    version: order.version,
    allocations: byLocation(order.pickList).map((allocation) => {
      const entry = values.lines[allocation.allocationId] ?? emptyEntry();
      return {
        allocationId: allocation.allocationId,
        quantity: isSerialized(allocation) ? entry.barcodes.length : Number(entry.quantity),
        barcodes: isSerialized(allocation) ? entry.barcodes : [],
      };
    }),
  };
}

/** The differences of `PICK_MISMATCH`, in the words of someone standing at a shelf. */
function mismatchText(code: string, allocation: PickAllocation, barcode: string | undefined) {
  const unit = barcode ?? 'A unit';
  const texts: Record<string, string> = {
    UNKNOWN_ALLOCATION: 'This line is no longer on the pick list. Refresh the page and check it.',
    DUPLICATE_ALLOCATION: 'This line was sent twice. Refresh the page and check it.',
    QUANTITY_MISMATCH: `The quantity is wrong: take exactly ${allocation.quantity.toLocaleString('en-US')} from ${allocation.locationCode}.`,
    BARCODES_NOT_ALLOWED: 'This product is picked by quantity, without unit barcodes.',
    UNEXPECTED_BARCODE: `${unit} is not one of the units to pick. Put it back and take a listed unit.`,
    BARCODE_OF_OTHER_ALLOCATION: `${unit} belongs to another line of the pick list. Remove it here.`,
    DUPLICATE_BARCODE: `${unit} was entered twice. Remove it and scan it once.`,
    MISSING_BARCODE: `${unit} is not scanned yet.`,
    MISSING_ALLOCATION: 'This line was not confirmed. Check it and confirm again.',
  };
  return texts[code];
}

export interface PickProblem {
  /** By allocation ID. */
  lines: Record<string, string[]>;
  /** What belongs to no line. */
  messages: string[];
}

/**
 * Puts each entry of `errors[]` at the line it is about: `i` of `allocations[i]` is the index in the
 * request that was sent.
 */
export function pickProblem(
  error: unknown,
  sent: PickInput,
  pickList: readonly PickAllocation[],
): PickProblem {
  const violations = error instanceof ApiError ? (error.problem?.errors ?? []) : [];
  const lines: Record<string, string[]> = {};
  const elsewhere: string[] = [];
  for (const violation of violations) {
    const [root, index, field, position] = toFormPath(violation.field).split('.');
    const entry = root === 'allocations' ? sent.allocations[Number(index)] : undefined;
    // a missing line has no index; the server names it in the text
    const allocation = pickList.find((a) =>
      entry
        ? a.allocationId === entry.allocationId
        : violation.message?.includes(a.allocationId) === true,
    );
    const barcode =
      field === 'barcodes' && position !== undefined
        ? entry?.barcodes?.[Number(position)]
        : allocation?.units.find((u) => violation.message?.includes(` ${u.barcode} `))?.barcode;
    const text =
      allocation && violation.code ? mismatchText(violation.code, allocation, barcode) : undefined;
    if (allocation && text) (lines[allocation.allocationId] ??= []).push(text);
    else elsewhere.push(violation.message ?? `${violation.field} is not valid`);
  }
  // without `errors[]` this is the friendly message of the code; those of the lines are done above
  const { unmapped } = mapProblemErrors(error, () => true);
  return { lines, messages: [...unmapped, ...elsewhere] };
}
