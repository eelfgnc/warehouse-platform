import type { LotDecision, LotStatus, LotUnit } from './types';

export const LOT_STATUS_LABELS: Record<LotStatus, string> = {
  AWAITING_DECISION: 'Awaiting decision',
  DISPOSAL_REQUESTED: 'To be disposed of',
  RETURN_REQUESTED: 'To be returned',
  DISPOSED: 'Disposed of',
  RETURNED: 'Returned to the seller',
};
export const LOT_STATUSES = Object.keys(LOT_STATUS_LABELS) as LotStatus[];

export const DECISION_LABELS: Record<LotDecision, string> = {
  DISPOSE: 'Dispose of the goods',
  RETURN_TO_SELLER: 'Return the goods to the seller',
};

export const UNIT_STATUS_LABELS: Record<LotUnit['status'], string> = {
  AVAILABLE: 'Available',
  RESERVED: 'Reserved',
  PICKED: 'Picked',
  PACKED: 'Packed',
  SHIPPED: 'Shipped',
  QUARANTINED: 'In quarantine',
  DISPOSED: 'Disposed of',
  RETURNED_TO_SELLER: 'Returned to the seller',
  LOST: 'Lost',
};

export const quantityText = (quantity: number): string =>
  `${quantity.toLocaleString('en-US')} ${quantity === 1 ? 'unit' : 'units'}`;
