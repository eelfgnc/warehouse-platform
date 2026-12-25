import { STATUS_LABELS, STATUSES } from './labels';
import type { StaffHistoryCause } from './staffTypes';
import type { UnitStatus } from './types';

// The seller texts in `labels` speak to the seller ("returned to you"); staff read them neutrally.
export const STAFF_STATUS_LABELS: Record<UnitStatus, string> = {
  ...STATUS_LABELS,
  RETURNED_TO_SELLER: 'Returned to seller',
};

export const STAFF_STATUS_OPTIONS = STATUSES.map((value) => ({
  value,
  label: STAFF_STATUS_LABELS[value],
}));

export const STAFF_CAUSE_LABELS: Record<StaffHistoryCause, string> = {
  PUT_AWAY: 'Put away',
  INSPECTION_REJECTED: 'Rejected at inspection',
  RESERVED: 'Reserved for an order',
  RELEASED: 'Reservation released',
  PICKED: 'Picked',
  PACKED: 'Packed',
  SHIPPED: 'Shipped',
  ADJUSTMENT: 'Stock adjustment',
  DISPOSAL: 'Disposed',
  RETURN_SHIPPED: 'Return shipped to the seller',
  MOVE: 'Moved to another location',
};
