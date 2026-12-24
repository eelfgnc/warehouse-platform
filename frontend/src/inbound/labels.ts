import type { ShipmentStatus } from './types';

export const STATUS_LABELS: Record<ShipmentStatus, string> = {
  DRAFT: 'Draft',
  SUBMITTED: 'Submitted',
  RECEIVED: 'Received',
  INSPECTED: 'Inspected',
  COMPLETED: 'Completed',
  CANCELLED: 'Cancelled',
};

export const STATUSES = Object.keys(STATUS_LABELS) as ShipmentStatus[];
export const STATUS_OPTIONS = STATUSES.map((value) => ({ value, label: STATUS_LABELS[value] }));

// The API types these two as plain strings; an unknown code is shown as it is.
const CANCEL_REASONS: Partial<Record<string, string>> = {
  NOT_ARRIVED: 'The shipment did not arrive',
  SELLER_REQUEST: 'Cancelled at your request',
  DAMAGED_IN_TRANSIT: 'Damaged in transit',
  OTHER: 'Other reason',
};
const RECEIPT_FLAGS: Partial<Record<string, string>> = {
  NOT_ARRIVED: 'Not arrived',
  DAMAGED_PACKAGING: 'Damaged packaging',
};

export const cancelReasonLabel = (code: string): string => CANCEL_REASONS[code] ?? code;
export const receiptFlagLabel = (flag: string): string => RECEIPT_FLAGS[flag] ?? flag;

/** A calendar date (`YYYY-MM-DD`): formatted in UTC so that no time zone moves it to another day. */
export const formatDate = (date: string): string =>
  new Date(date).toLocaleDateString('en-US', { dateStyle: 'medium', timeZone: 'UTC' });
