import { codeOf } from '../api/outcome';
import { ApiError } from '../api/problem';
import { mapProblemErrors, toFormPath } from '../api/problemForm';
import { count } from '../stock-moves/moveValues';
import type { AdjustmentInput, DamageReason, Reason, Source } from './types';

/** Limits of one adjustment (UC-INVENTORY-008, TL-12). */
export const MAX_UNITS = 2_000;
export const MAX_QUANTITY = 100_000;
export const MAX_NOTE = 1000;
export const MAX_SELLER_NOTE = 500;

export type Direction = 'add' | 'remove';

export interface AdjustmentValues {
  reason: Reason | null;
  /** Count corrections only; the other reasons go one way. */
  direction: Direction | null;
  /** By quantity, as typed, without a sign. */
  quantity: string;
  /** Serialized products: the scanned barcodes, in the order of scanning. */
  barcodes: string[];
  /** Typed or scanned, but not yet taken over. */
  scan: string;
  damageReason: DamageReason | null;
  quarantineLocationId: string | null;
  note: string;
  sellerNote: string;
}

export const emptyAdjustment = (): AdjustmentValues => ({
  reason: null,
  direction: null,
  quantity: '',
  barcodes: [],
  scan: '',
  damageReason: null,
  quarantineLocationId: null,
  note: '',
  sellerNote: '',
});

export const hasEntries = (v: AdjustmentValues) =>
  v.reason !== null ||
  v.direction !== null ||
  v.quantity !== '' ||
  v.barcodes.length > 0 ||
  v.scan.trim() !== '' ||
  v.damageReason !== null ||
  v.quarantineLocationId !== null ||
  v.note.trim() !== '' ||
  v.sellerNote.trim() !== '';

/** 1 if the adjustment adds stock, -1 if it takes some away, undefined while not chosen. */
export function signOf(values: Pick<AdjustmentValues, 'reason' | 'direction'>) {
  if (values.reason === 'FOUND') return 1;
  if (values.reason === 'LOST' || values.reason === 'DAMAGED') return -1;
  if (values.reason === 'COUNT_CORRECTION' && values.direction) {
    return values.direction === 'add' ? 1 : -1;
  }
  return undefined;
}

/** The change of the stock as entered; undefined while it cannot be told. */
export function deltaOf(values: AdjustmentValues, source: Source): number | undefined {
  const sign = signOf(values);
  if (sign === undefined) return undefined;
  if (source.trackingMode === 'SERIALIZED') {
    return values.barcodes.length ? sign * values.barcodes.length : undefined;
  }
  const text = values.quantity.trim();
  const quantity = /^\d+$/.test(text) ? Number(text) : 0;
  return quantity >= 1 ? sign * quantity : undefined;
}

/** Why the stock as last read does not allow this change (BR-2). */
export function stockProblem(delta: number, source: Source): string | undefined {
  if (delta > 0) return undefined;
  if (-delta > source.onHand) return `Only ${count(source.onHand)} are at this location`;
  if (-delta > source.available) {
    return `Only ${count(source.available)} can be removed: ${count(source.reserved)} are reserved for orders`;
  }
  return undefined;
}

export const adjustmentValidation = (source: Source) => (values: AdjustmentValues) => {
  const errors: Record<string, string> = {};
  if (!values.reason) errors.reason = 'Choose a reason';
  if (values.reason === 'COUNT_CORRECTION' && !values.direction) {
    errors.direction = 'Choose whether stock is added or removed';
  }
  const delta = deltaOf(values, source);
  const tooMany = delta === undefined ? undefined : stockProblem(delta, source);
  if (source.trackingMode === 'SERIALIZED') {
    if (values.scan.trim()) errors.scan = 'Press Enter to add this barcode, or clear the field';
    else if (values.barcodes.length === 0) errors.scan = 'Scan the units';
    else if (tooMany) errors.scan = tooMany;
  } else {
    const text = values.quantity.trim();
    if (!text) errors.quantity = 'Enter how many';
    else if (!/^\d+$/.test(text) || Number(text) < 1) {
      errors.quantity = 'Enter a whole number of 1 or more, without a sign';
    } else if (Number(text) > MAX_QUANTITY) {
      errors.quantity = `At most ${count(MAX_QUANTITY)} in one adjustment`;
    } else if (tooMany) errors.quantity = tooMany;
  }
  if (values.reason === 'DAMAGED') {
    if (!values.damageReason) errors.damageReason = 'Select what is wrong with the goods';
    if (!values.quarantineLocationId) {
      errors.quarantineLocationId = 'Select where the damaged goods are put';
    }
    if (values.damageReason === 'OTHER' && !values.sellerNote.trim()) {
      errors.sellerNote = 'Required for “Other”: tell the seller what is wrong';
    }
  }
  if (!values.note.trim()) errors.note = 'Enter a note for the staff';
  else if (values.note.length > MAX_NOTE) errors.note = `At most ${count(MAX_NOTE)} characters`;
  if (values.sellerNote.length > MAX_SELLER_NOTE) {
    errors.sellerNote = `At most ${MAX_SELLER_NOTE} characters`;
  }
  return errors;
};

/** For values that passed the validation. */
export function toAdjustmentInput(
  values: AdjustmentValues,
  source: Source,
  attachmentIds: string[],
): AdjustmentInput {
  const damaged = values.reason === 'DAMAGED';
  return {
    productId: source.productId,
    locationId: source.locationId,
    reasonCode: values.reason ?? 'COUNT_CORRECTION',
    ...(source.trackingMode === 'SERIALIZED'
      ? { unitBarcodes: values.barcodes }
      : { quantityDelta: deltaOf(values, source) }),
    note: values.note.trim(),
    ...(values.sellerNote.trim() ? { sellerNote: values.sellerNote.trim() } : {}),
    ...(damaged
      ? {
          damageReasonCode: values.damageReason ?? undefined,
          quarantineLocationId: values.quarantineLocationId ?? undefined,
          ...(attachmentIds.length ? { attachmentIds } : {}),
        }
      : {}),
  };
}

type Field =
  'quantity' | 'scan' | 'damageReason' | 'quarantineLocationId' | 'note' | 'sellerNote' | 'photos';

export interface AdjustmentProblem {
  /** What belongs to no field. */
  messages: string[];
  /** By form field. */
  fields: Partial<Record<Field, string>>;
  /** By barcode, so that a mark stays at its row when another row is removed. */
  rows: Record<string, string>;
}

const FIELDS: Record<string, Field> = {
  quantityDelta: 'quantity',
  unitBarcodes: 'scan',
  damageReasonCode: 'damageReason',
  quarantineLocationId: 'quarantineLocationId',
  note: 'note',
  sellerNote: 'sellerNote',
  attachmentIds: 'photos',
};

/** The domain codes that are about one field. */
const CODE_FIELDS: Record<string, [Field, string]> = {
  DAMAGE_REASON_REQUIRED: ['damageReason', 'Select what is wrong with the goods'],
  REJECTION_NOTE_REQUIRED: ['sellerNote', 'Required for “Other”: tell the seller what is wrong'],
  QUARANTINE_LOCATION_REQUIRED: [
    'quarantineLocationId',
    'Select an active quarantine location of this warehouse',
  ],
  INVALID_ATTACHMENT: ['photos', 'Remove the marked photos and add them again'],
};

function codeMessage(code: string, reason: Reason): string | undefined {
  switch (code) {
    case 'RESERVED_STOCK_PROTECTED':
      return 'Some of this stock is reserved for orders, and an adjustment never takes reserved stock. Nothing was changed.';
    case 'NEGATIVE_STOCK_NOT_ALLOWED':
      return 'The location no longer holds that many: someone else changed it in the meantime. Nothing was changed.';
    case 'INVALID_LOCATION':
      return 'Stock can only be adjusted at an active storage location of one of your warehouses, and this one is not (any more). Nothing was changed.';
    case 'QUARANTINE_LOCATION_REQUIRED':
      return 'The quarantine location cannot be used (any more). Nothing was changed; choose it again.';
    case 'UNKNOWN_UNIT_BARCODE':
      return reason === 'FOUND'
        ? 'Not every barcode is a lost unit of this product. A unit that is not recorded as lost cannot be found. Nothing was changed; remove the marked barcodes.'
        : 'Not every barcode is an available unit of this product at this location: it may be unknown, of another product, somewhere else, or already picked, lost or quarantined. Nothing was changed; remove the marked barcodes.';
    case 'UNIT_WAREHOUSE_MISMATCH':
      return 'A unit can only be found in the warehouse where it was written off as lost. Nothing was changed.';
    case 'COUNT_CORRECTION_NOT_ALLOWED_FOR_SERIALIZED':
      return 'A serialized product is corrected with Lost or Found and unit barcodes. Nothing was changed.';
    case 'INVALID_ATTACHMENT':
      return 'A photo cannot be used any more. Nothing was changed.';
    case 'RESOURCE_NOT_FOUND':
      return 'This product is not known to the inventory. Nothing was changed.';
    default:
      return undefined;
  }
}

export function adjustmentProblem(error: unknown, sent: AdjustmentInput): AdjustmentProblem {
  const fields: AdjustmentProblem['fields'] = {};
  const rows: Record<string, string> = {};
  const others: string[] = [];
  const violations = error instanceof ApiError ? (error.problem?.errors ?? []) : [];
  for (const violation of violations) {
    const [root = '', index] = toFormPath(violation.field).split('.');
    const barcode = index === undefined ? undefined : sent.unitBarcodes?.[Number(index)];
    const field = FIELDS[root];
    const message = violation.message ?? 'This value is not valid';
    if (root === 'unitBarcodes' && barcode !== undefined) {
      rows[barcode] =
        violation.code !== 'UNKNOWN_UNIT_BARCODE'
          ? message
          : sent.reasonCode === 'FOUND'
            ? 'Not a lost unit of this product'
            : 'Not an available unit of this product at this location';
    } else if (field) fields[field] = message;
    else others.push(`${violation.field}: ${message}`);
  }
  const code = codeOf(error) ?? '';
  const [codeField, hint] = CODE_FIELDS[code] ?? [];
  if (codeField && hint) fields[codeField] = hint;
  const known = codeMessage(code, sent.reasonCode);
  if (known) return { messages: [known, ...others], fields, rows };
  if (violations.length === 0) {
    return { messages: mapProblemErrors(error, () => false).unmapped, fields, rows };
  }
  return { messages: others.length ? others : ['Check the marked fields.'], fields, rows };
}
