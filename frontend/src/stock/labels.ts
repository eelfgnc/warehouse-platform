import type { Adjustment, HistoryCause, UnitStatus } from './types';

export const ADJUSTMENT_REASON_LABELS: Record<Adjustment['reasonCode'], string> = {
  COUNT_CORRECTION: 'Count correction',
  LOST: 'Lost',
  FOUND: 'Found',
  DAMAGED: 'Damaged',
};

export const STATUS_LABELS: Record<UnitStatus, string> = {
  AVAILABLE: 'Available',
  RESERVED: 'Reserved',
  PICKED: 'Picked',
  PACKED: 'Packed',
  SHIPPED: 'Shipped',
  QUARANTINED: 'In quarantine',
  DISPOSED: 'Disposed',
  RETURNED_TO_SELLER: 'Returned to you',
  LOST: 'Lost',
};
export const STATUSES = Object.keys(STATUS_LABELS) as UnitStatus[];
export const STATUS_OPTIONS = STATUSES.map((value) => ({ value, label: STATUS_LABELS[value] }));

/** The seller only learns the kind of cause, never which order, shipment or lot (OD-1). */
export const CAUSE_LABELS: Record<HistoryCause, string> = {
  PUT_AWAY: 'Stored in the warehouse',
  INSPECTION_REJECTED: 'Rejected at inspection',
  RESERVED: 'Reserved for an order',
  RELEASED: 'Reservation released',
  PICKED: 'Picked',
  PACKED: 'Packed',
  SHIPPED: 'Shipped',
  ADJUSTMENT: 'Stock correction',
  DISPOSAL: 'Disposed',
  RETURN_SHIPPED: 'Return shipped to you',
};
