import type { StaffCancelReasonCode } from './staffTypes';

// Staff read the reason codes neutrally (TL-36); the seller texts in `labels` speak to the seller.
export const STAFF_ORDER_CANCEL_REASONS: Record<StaffCancelReasonCode, string> = {
  ITEM_NOT_FOUND: 'Item could not be found (also a short pick)',
  ITEM_DAMAGED: 'Item damaged',
  SELLER_REQUEST: 'Requested by the seller',
  ADDRESS_ISSUE: 'Problem with the recipient address',
  OTHER: 'Other reason',
};

const CANCELLED_BY: Partial<Record<string, string>> = {
  SELLER: 'The seller',
  WAREHOUSE_MANAGER: 'Warehouse manager',
  ADMIN: 'Administrator',
};

export const staffCancelReasonLabel = (code: string): string =>
  STAFF_ORDER_CANCEL_REASONS[code as StaffCancelReasonCode] ?? code;
export const staffCancelledByLabel = (role: string): string => CANCELLED_BY[role] ?? role;
