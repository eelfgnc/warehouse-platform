import { mapProblemErrors } from '../api/problemForm';
import { toCount } from './receiptValues';
import type { PutAwayInput, StaffShipment, StaffShipmentLine } from './types';

/** One place for goods of a line. */
export interface Placement {
  /** Keeps the fields of a row together when another row is removed. */
  key: string;
  location: { id: string; code: string } | null;
  /** By quantity: empty until typed; text that is no usable number stays text. */
  quantity: number | string;
  /** Serialized products: the units placed here, in the order of scanning. */
  barcodes: string[];
  /** Typed or scanned, but not yet taken over. */
  scan: string;
}

export interface PutAwayValues {
  /** In the order of the shipment's lines. */
  lines: { rows: Placement[] }[];
}

export const accepted = (line: StaffShipmentLine) => line.acceptedQuantity ?? 0;

/** Accepted and not yet put away. */
export const remaining = (line: StaffShipmentLine) =>
  line.remainingPutAwayQuantity ?? Math.max(accepted(line) - line.putAwayQuantity, 0);

/** The units of a serialized line that still have to be placed (BR-4). */
export const openBarcodes = (line: StaffShipmentLine) =>
  new Set(
    line.units.filter((u) => u.outcome === 'ACCEPTED' && !u.placed).map((unit) => unit.barcode),
  );

export const newPlacement = (): Placement => ({
  key: crypto.randomUUID(),
  location: null,
  quantity: '',
  barcodes: [],
  scan: '',
});

export const emptyPutAway = (shipment: StaffShipment): PutAwayValues => ({
  lines: shipment.lines.map((line) => ({ rows: remaining(line) > 0 ? [newPlacement()] : [] })),
});

/** A row with nothing in it is left out: a put away may cover only some lines (A1). */
export const isBlank = (row: Placement) =>
  !row.location && row.quantity === '' && row.barcodes.length === 0 && !row.scan.trim();

export const hasEntries = (values: PutAwayValues) =>
  values.lines.some((line) => line.rows.some((row) => !isBlank(row)));

function checkLine(
  line: StaffShipmentLine,
  rows: Placement[],
  path: string,
  errors: Record<string, string>,
) {
  const left = remaining(line);
  const open = openBarcodes(line);
  const places = new Set<string>();
  let total = 0;
  rows.forEach((row, index) => {
    if (isBlank(row)) return;
    const field = `${path}.rows.${index}`;
    if (!row.location) {
      errors[`${field}.location`] = 'Select a location';
    } else if (places.has(row.location.id)) {
      errors[`${field}.location`] = 'This location is already used for this line';
    } else {
      places.add(row.location.id);
    }

    if (line.trackingMode === 'SERIALIZED') {
      const gone = row.barcodes.find((barcode) => !open.has(barcode));
      if (row.scan.trim()) {
        errors[`${field}.scan`] = 'Add this barcode or clear the field';
      }
      if (gone) {
        errors[`${field}.barcodes`] = `${gone} is no longer waiting to be put away. Remove it.`;
      } else if (row.barcodes.length === 0 && !row.scan.trim()) {
        errors[`${field}.barcodes`] = 'Scan at least one unit';
      }
      return;
    }

    const quantity = toCount(row.quantity);
    if (quantity === undefined || quantity === 0) {
      errors[`${field}.quantity`] =
        row.quantity === '' ? 'Enter the quantity' : 'Enter a whole number of at least 1';
      return;
    }
    total += quantity;
    if (total > left) {
      errors[`${field}.quantity`] =
        `Only ${left.toLocaleString('en-US')} left to put away on this line`;
    }
  });
}

/** The rules of UC-INBOUND-010 that need no server; the server checks all of them again. */
export const putAwayValidation = (shipment: StaffShipment) => (values: PutAwayValues) => {
  const errors: Record<string, string> = {};
  shipment.lines.forEach((line, index) => {
    checkLine(line, values.lines[index]?.rows ?? [], `lines.${index}`, errors);
  });
  return errors;
};

/** TL-12a: the entries (one per line and location) of one request. */
const MAX_PUT_AWAY_ITEMS = 5_000;

export interface PutAwayRequest {
  input: PutAwayInput;
  /** For each item of the request the form path of its row, which server errors rely on. */
  origins: { path: string; serialized: boolean; barcodes: string[] }[];
}

/** Only for validated values. No version is sent: others may put away at the same time (BR-5). */
export function toPutAway(values: PutAwayValues, shipment: StaffShipment): PutAwayRequest {
  const items: PutAwayInput['items'] = [];
  const origins: PutAwayRequest['origins'] = [];
  shipment.lines.forEach((line, lineIndex) => {
    const serialized = line.trackingMode === 'SERIALIZED';
    values.lines[lineIndex]?.rows.forEach((row, rowIndex) => {
      if (isBlank(row) || !row.location) return;
      items.push({
        lineId: line.id,
        locationId: row.location.id,
        ...(serialized ? { unitBarcodes: row.barcodes } : { quantity: Number(row.quantity) }),
      });
      origins.push({
        path: `lines.${lineIndex}.rows.${rowIndex}`,
        serialized,
        barcodes: row.barcodes,
      });
    });
  });
  return { input: { items }, origins };
}

/** Why a request is too large to be sent, or undefined. */
export function putAwaySizeProblem({ input }: PutAwayRequest): string | undefined {
  const count = input.items.length;
  if (count <= MAX_PUT_AWAY_ITEMS) return undefined;
  return `One put away can hold at most ${MAX_PUT_AWAY_ITEMS.toLocaleString('en-US')} entries (one per line and location); this one has ${count.toLocaleString('en-US')}. Record it in several steps.`;
}

const SERVER_FIELDS = [
  'items.*.locationId',
  'items.*.quantity',
  'items.*.unitBarcodes',
  'items.*.unitBarcodes.*',
];

/** The field errors (form paths) and general messages of a refused put away. */
export function putAwayProblem(error: unknown, { origins }: PutAwayRequest) {
  const { fieldErrors, unmapped } = mapProblemErrors(error, SERVER_FIELDS);
  const mapped: Record<string, string> = {};
  const messages = [...unmapped];
  for (const [path, message] of Object.entries(fieldErrors)) {
    const [, item, field, position] = path.split('.');
    const origin = origins[Number(item)];
    if (!origin) {
      messages.push(message);
    } else if (field === 'locationId') {
      mapped[`${origin.path}.location`] = message;
    } else {
      // a serialized row has no quantity field: everything about it belongs to its barcodes
      const barcode = position === undefined ? undefined : origin.barcodes[Number(position)];
      const target = `${origin.path}.${origin.serialized ? 'barcodes' : 'quantity'}`;
      mapped[target] ??= barcode ? `${barcode}: ${message}` : message;
    }
  }
  return { fieldErrors: mapped, messages };
}
