/*
 * Absence dates are calendar dates (`YYYY-MM-DD`, comparable as text). "Today" is the local date of
 * each warehouse of the member (TL-17, TL-24), which only the service knows for certain, so the UI
 * allows for every time zone there is (UTC-12 to UTC+14).
 */
const HOUR = 3_600_000;
const DAY = 24 * HOUR;
export const MAX_SPAN_DAYS = 366;

const dateAt = (offsetHours: number) =>
  new Date(Date.now() + offsetHours * HOUR).toISOString().slice(0, 10);

/** Ended before today in every time zone. */
export const isSurelyPast = (toDate: string): boolean => toDate < dateAt(-12);

/** Today of some time zone lies in the period. */
export const mayCoverToday = (fromDate: string, toDate: string): boolean =>
  fromDate <= dateAt(14) && toDate >= dateAt(-12);

export const daysBetween = (fromDate: string, toDate: string): number =>
  (Date.parse(toDate) - Date.parse(fromDate)) / DAY;
