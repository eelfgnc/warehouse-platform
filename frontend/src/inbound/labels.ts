import type { CancelReasonCode, RejectionReason, ShipmentStatus, UnitOutcome } from './types';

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

// Staff read the reason codes neutrally; the seller texts above speak to the seller.
export const STAFF_CANCEL_REASONS: Record<CancelReasonCode, string> = {
  NOT_ARRIVED: 'Not arrived',
  SELLER_REQUEST: 'Requested by the seller',
  DAMAGED_IN_TRANSIT: 'Damaged in transit',
  OTHER: 'Other reason',
};

/** UC-INBOUND-009, BR-2. */
export const REJECTION_REASON_LABELS: Record<RejectionReason, string> = {
  DAMAGED: 'Damaged',
  DEFECTIVE: 'Defective',
  WRONG_ITEM: 'Wrong item',
  EXPIRED: 'Expired',
  MISSING_PARTS: 'Missing parts',
  NOT_LABELED: 'Not labeled',
  OTHER: 'Other',
};

export const OUTCOME_LABELS: Record<UnitOutcome, string> = {
  ACCEPTED: 'Accepted',
  REJECTED: 'Rejected',
};

export const REJECTION_REASONS = Object.keys(REJECTION_REASON_LABELS) as RejectionReason[];

/** Expected against received quantity; undefined before receipt or when both match. */
export function countDifference(expected: number, received: number | undefined) {
  if (received === undefined) return undefined;
  const delta = received - expected;
  if (delta === 0) return undefined;
  return `${Math.abs(delta).toLocaleString('en-US')} ${delta < 0 ? 'short' : 'extra'}`;
}

export const cancelReasonLabel = (code: string): string => CANCEL_REASONS[code] ?? code;
export const receiptFlagLabel = (flag: string): string => RECEIPT_FLAGS[flag] ?? flag;

/** A calendar date (`YYYY-MM-DD`): formatted in UTC so that no time zone moves it to another day. */
export const formatDate = (date: string): string =>
  new Date(date).toLocaleDateString('en-US', { dateStyle: 'medium', timeZone: 'UTC' });
