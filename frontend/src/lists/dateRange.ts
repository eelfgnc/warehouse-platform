/** ISO calendar dates (`YYYY-MM-DD`); strings of this format compare correctly as text. */
export interface DateRange {
  from?: string;
  to?: string;
}

const ISO_DATE = /^(\d{4})-(\d{2})-(\d{2})$/;

/** True for a real calendar date in `YYYY-MM-DD` form (`2026-02-30` is not). */
export function isIsoDate(value: string | undefined): value is string {
  const m = value === undefined ? null : ISO_DATE.exec(value);
  if (!m) return false;
  const [y, mo, d] = [Number(m[1]), Number(m[2]), Number(m[3])];
  const date = new Date(y, mo - 1, d);
  return date.getFullYear() === y && date.getMonth() === mo - 1 && date.getDate() === d;
}

/** A range is valid when both bounds (if present) are ISO dates and `from` is not after `to`. */
export function isValidDateRange(range: DateRange): boolean {
  if (range.from !== undefined && !isIsoDate(range.from)) return false;
  if (range.to !== undefined && !isIsoDate(range.to)) return false;
  return !(range.from && range.to && range.from > range.to);
}

/**
 * The day after an ISO date, for an exclusive `...To` filter on dates when the picked end day is
 * meant to be included. Undefined after the last date of the format.
 */
export function nextDate(date: string): string | undefined {
  const [y, m, d] = date.split('-').map(Number) as [number, number, number];
  const next = new Date(Date.UTC(y, m - 1, d + 1)).toISOString().slice(0, 10);
  return isIsoDate(next) ? next : undefined;
}

/**
 * Which bound of an instant range a picked date stands for (api-conventions section 6):
 * `start` is the first moment of the day (`createdFrom`, inclusive);
 * `end-exclusive` is the first moment of the NEXT day (`createdTo`, exclusive), so the picked end
 * day is fully included.
 */
export type InstantBound = 'start' | 'end-exclusive';

/**
 * Converts a picked calendar date to the ISO instant a `...From` / `...To` list filter expects,
 * using the user's time zone. Use this for filters on instants (`createdFrom`, `createdTo`);
 * filters on dates (absence periods, TL-13) take the picked `YYYY-MM-DD` as is.
 */
export function toInstant(date: string, bound: InstantBound): string {
  const [y, m, d] = date.split('-').map(Number) as [number, number, number];
  return new Date(y, m - 1, d + (bound === 'end-exclusive' ? 1 : 0)).toISOString();
}
