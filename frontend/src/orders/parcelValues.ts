import type { PackInput, Parcel } from './staffTypes';

export type WeightUnit = 'kg' | 'g';
export type LengthUnit = 'cm' | 'mm';
type Unit = WeightUnit | LengthUnit;

/** As typed. The fields are named like those of the API, so that its `errors[]` find them. */
export interface ParcelValues {
  weightUnit: WeightUnit;
  lengthUnit: LengthUnit;
  weightGrams: string;
  lengthMm: string;
  widthMm: string;
  heightMm: string;
}

export const emptyParcel = (): ParcelValues => ({
  weightUnit: 'kg',
  lengthUnit: 'cm',
  weightGrams: '',
  lengthMm: '',
  widthMm: '',
  heightMm: '',
});

export const PARCEL_FIELDS = ['weightGrams', 'lengthMm', 'widthMm', 'heightMm'] as const;
export type ParcelField = (typeof PARCEL_FIELDS)[number];

/** How many decimals of a unit are still whole grams or millimetres. */
const DECIMALS: Record<Unit, number> = { kg: 3, g: 0, cm: 1, mm: 0 };
/** UC-FULFILLMENT-011 BR-2 (TL-12), in grams and millimetres. */
const MAXIMUM: Record<ParcelField, number> = {
  weightGrams: 1_000_000,
  lengthMm: 3_000,
  widthMm: 3_000,
  heightMm: 3_000,
};
const NAMES: Record<ParcelField, string> = {
  weightGrams: 'the weight',
  lengthMm: 'the length',
  widthMm: 'the width',
  heightMm: 'the height',
};

export const unitOf = (values: ParcelValues, field: ParcelField): Unit =>
  field === 'weightGrams' ? values.weightUnit : values.lengthUnit;

/** A number of grams or millimetres in the given unit. */
export const inUnit = (value: number, unit: Unit) =>
  `${(value / 10 ** DECIMALS[unit]).toLocaleString('en-US', { maximumFractionDigits: 3 })} ${unit}`;

/**
 * The typed text in grams or millimetres, or what is wrong with it. Decimal comma and point are the
 * same; thousands separators are refused, as "1,000" could mean one or a thousand. The digits are
 * shifted as text, so nothing is rounded.
 */
export function parseMeasure(
  text: string,
  field: ParcelField,
  unit: Unit,
): { value: number } | { problem: string } {
  const typed = text.trim();
  if (!typed) return { problem: `Enter ${NAMES[field]}` };
  const decimals = DECIMALS[unit];
  const match = /^(\d*)(?:[.,](\d*))?$/.exec(typed);
  const [, whole = '', fraction] = match ?? [];
  if (!match || (!whole && !fraction)) {
    return { problem: 'Enter a number, without spaces or thousands separators' };
  }
  if (decimals === 0 && fraction !== undefined) {
    return {
      problem: `Enter whole ${unit === 'g' ? 'grams' : 'millimetres'}, without comma or point`,
    };
  }
  if (/[1-9]/.test(fraction?.slice(decimals) ?? '')) {
    return { problem: `At most ${decimals} ${decimals === 1 ? 'decimal' : 'decimals'} in ${unit}` };
  }
  const value = Number(whole + (fraction ?? '').slice(0, decimals).padEnd(decimals, '0'));
  if (value < 1) return { problem: 'Must be more than 0' };
  if (value > MAXIMUM[field]) return { problem: `At most ${inUnit(MAXIMUM[field], unit)}` };
  return { value };
}

/** Under a field: what will be recorded, or the limit as long as there is nothing to record. */
export function measureHint(values: ParcelValues, field: ParcelField): string {
  const unit = unitOf(values, field);
  const parsed = parseMeasure(values[field], field, unit);
  if (!('value' in parsed)) return `At most ${inUnit(MAXIMUM[field], unit)}`;
  return `= ${inUnit(parsed.value, field === 'weightGrams' ? 'g' : 'mm')}`;
}

export const parcelValidation = Object.fromEntries(
  PARCEL_FIELDS.map((field) => [
    field,
    (text: string, values: ParcelValues) => {
      const parsed = parseMeasure(text, field, unitOf(values, field));
      return 'problem' in parsed ? parsed.problem : null;
    },
  ]),
);

/** For values that passed `parcelValidation`. Without photos no `attachmentIds` is sent. */
export function toPackInput(
  values: ParcelValues,
  version: number,
  attachmentIds: string[] = [],
): PackInput {
  const of = (field: ParcelField) => {
    const parsed = parseMeasure(values[field], field, unitOf(values, field));
    return 'value' in parsed ? parsed.value : 0;
  };
  return {
    version,
    weightGrams: of('weightGrams'),
    lengthMm: of('lengthMm'),
    widthMm: of('widthMm'),
    heightMm: of('heightMm'),
    ...(attachmentIds.length ? { attachmentIds } : {}),
  };
}

export const parcelText = (parcel: Omit<Parcel, 'attachmentIds'>) =>
  `${inUnit(parcel.weightGrams, 'g')}, ` +
  `${parcel.lengthMm.toLocaleString('en-US')} x ${parcel.widthMm.toLocaleString('en-US')} x ${inUnit(parcel.heightMm, 'mm')}`;

/** Whether what was typed (all fields valid) is something else than what is recorded. */
export function differsFrom(values: ParcelValues, parcel: Parcel): boolean {
  return PARCEL_FIELDS.some((field) => {
    const parsed = parseMeasure(values[field], field, unitOf(values, field));
    return 'value' in parsed && parsed.value !== parcel[field];
  });
}
