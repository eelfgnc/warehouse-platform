import { codeOf } from '../api/outcome';
import { ApiError } from '../api/problem';
import { mapProblemErrors, toFormPath } from '../api/problemForm';
import type { StaffStockItem } from '../stock/staffTypes';
import type { MoveInput } from './types';

/** Limits of one move (UC-INVENTORY-021, TL-12). */
export const MAX_UNITS = 100;
export const MAX_QUANTITY = 100_000;
export const MAX_NOTE = 1000;

export interface Target {
  id: string;
  code: string;
}

export interface MoveValues {
  target: Target | null;
  /** By quantity, as typed. */
  quantity: string;
  /** Serialized products: the scanned barcodes, in the order of scanning. */
  barcodes: string[];
  /** Typed or scanned, but not yet taken over. */
  scan: string;
  note: string;
}

export const emptyMove = (): MoveValues => ({
  target: null,
  quantity: '',
  barcodes: [],
  scan: '',
  note: '',
});

export const hasEntries = (v: MoveValues) =>
  v.target !== null ||
  v.quantity !== '' ||
  v.barcodes.length > 0 ||
  v.scan.trim() !== '' ||
  v.note.trim() !== '';

export const count = (value: number) => value.toLocaleString('en-US');

export function quantityProblem(text: string, stock: StaffStockItem): string | undefined {
  const trimmed = text.trim();
  if (!trimmed) return 'Enter how many to move';
  if (!/^\d+$/.test(trimmed) || Number(trimmed) < 1) return 'Enter a whole number of 1 or more';
  const quantity = Number(trimmed);
  if (quantity > MAX_QUANTITY) return `At most ${count(MAX_QUANTITY)} can be moved at once`;
  if (quantity > stock.onHand) return `Only ${count(stock.onHand)} are at this location`;
  if (quantity > stock.available) {
    return `Only ${count(stock.available)} can be moved: ${count(stock.reserved)} are reserved for orders`;
  }
  return undefined;
}

export const moveValidation = (stock: StaffStockItem) => (values: MoveValues) => {
  const errors: Record<string, string> = {};
  if (!values.target) errors.target = 'Scan or choose the target location';
  else if (values.target.id === stock.locationId) {
    errors.target = 'The target must be another location than the source';
  }
  if (stock.trackingMode === 'SERIALIZED') {
    if (values.scan.trim()) errors.scan = 'Press Enter to add this barcode, or clear the field';
    else if (values.barcodes.length === 0) errors.scan = 'Scan the units that you move';
  } else {
    const problem = quantityProblem(values.quantity, stock);
    if (problem) errors.quantity = problem;
  }
  if (values.note.length > MAX_NOTE) errors.note = `At most ${count(MAX_NOTE)} characters`;
  return errors;
};

export function toMoveInput(values: MoveValues, stock: StaffStockItem): MoveInput {
  return {
    productId: stock.productId,
    fromLocationId: stock.locationId,
    toLocationId: values.target?.id ?? '',
    ...(stock.trackingMode === 'SERIALIZED'
      ? { unitBarcodes: values.barcodes }
      : { quantity: Number(values.quantity) }),
    ...(values.note.trim() ? { note: values.note.trim() } : {}),
  };
}

export interface MoveProblem {
  /** What belongs to no field. */
  messages: string[];
  /** By form field. */
  fields: Partial<Record<'target' | 'quantity' | 'scan' | 'note', string>>;
  /** By barcode, so that a mark stays at its row when another row is removed. */
  rows: Record<string, string>;
}

const CODE_MESSAGES: Record<string, string> = {
  RESERVED_STOCK_PROTECTED:
    'Some of this stock is reserved for orders. Reserved stock cannot be moved: it stays here until it is picked or the order is cancelled. Nothing was moved.',
  NEGATIVE_STOCK_NOT_ALLOWED:
    'The source location no longer holds that many: someone else changed it in the meantime. Nothing was moved.',
  INVALID_LOCATION:
    'A location can no longer be used. The target must be an active storage location in the warehouse of the source, and the source must be in one of your warehouses. Nothing was moved; choose the target again.',
  UNKNOWN_UNIT_BARCODE:
    'Not every barcode is an available unit of this product at the source location: it may be unknown, of another product, somewhere else, or already picked, lost or quarantined. Nothing was moved; remove the marked barcodes.',
  RESOURCE_NOT_FOUND: 'This product is not known to the inventory. Nothing was moved.',
};

const FIELDS: Record<string, keyof MoveProblem['fields']> = {
  toLocationId: 'target',
  quantity: 'quantity',
  unitBarcodes: 'scan',
  note: 'note',
};

export function moveProblem(error: unknown, sent: MoveInput): MoveProblem {
  const fields: MoveProblem['fields'] = {};
  const rows: Record<string, string> = {};
  const others: string[] = [];
  const violations = error instanceof ApiError ? (error.problem?.errors ?? []) : [];
  for (const violation of violations) {
    const [root = '', index] = toFormPath(violation.field).split('.');
    const barcode = index === undefined ? undefined : sent.unitBarcodes?.[Number(index)];
    const field = index === undefined ? FIELDS[root] : undefined;
    const message = violation.message ?? 'This value is not valid';
    if (root === 'unitBarcodes' && barcode !== undefined) {
      rows[barcode] =
        violation.code === 'UNKNOWN_UNIT_BARCODE'
          ? 'Not an available unit of this product at the source location'
          : message;
    } else if (field) fields[field] = message;
    else others.push(`${violation.field}: ${message}`);
  }
  const known = CODE_MESSAGES[codeOf(error) ?? ''];
  if (known) return { messages: [known, ...others], fields, rows };
  if (violations.length === 0) {
    return { messages: mapProblemErrors(error, () => false).unmapped, fields, rows };
  }
  return { messages: others.length ? others : ['Check the marked fields.'], fields, rows };
}
