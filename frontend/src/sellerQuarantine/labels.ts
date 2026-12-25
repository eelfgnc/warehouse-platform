import type { LotDecision, LotStatus } from './types';

/** The wording of the staff screens, seen from the seller. */
export const LOT_STATUS_LABELS: Record<LotStatus, string> = {
  AWAITING_DECISION: 'Awaiting decision',
  DISPOSAL_REQUESTED: 'To be disposed of',
  RETURN_REQUESTED: 'To be returned',
  DISPOSED: 'Disposed of',
  RETURNED: 'Returned to you',
};
export const LOT_STATUSES = Object.keys(LOT_STATUS_LABELS) as LotStatus[];

export const DECISION_LABELS: Record<LotDecision, string> = {
  DISPOSE: 'Dispose of the goods',
  RETURN_TO_SELLER: 'Return the goods',
};

export const quantityText = (quantity: number): string =>
  `${quantity.toLocaleString('en-US')} ${quantity === 1 ? 'unit' : 'units'}`;
