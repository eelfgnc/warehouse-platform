import type { OrderStatus, OrderType } from './types';

export const STATUS_LABELS: Record<OrderStatus, string> = {
  AWAITING_RESERVATION: 'Awaiting reservation',
  ON_HOLD: 'On hold',
  READY_FOR_PICKING: 'Ready for picking',
  PICKING: 'Picking',
  PICKED: 'Picked',
  PACKED: 'Packed',
  SHIPPED: 'Shipped',
  CANCELLED: 'Cancelled',
};
export const STATUSES = Object.keys(STATUS_LABELS) as OrderStatus[];
export const STATUS_OPTIONS = STATUSES.map((value) => ({ value, label: STATUS_LABELS[value] }));

export const TYPE_LABELS: Record<OrderType, string> = {
  STANDARD: 'Standard',
  RETURN_TO_SELLER: 'Return to seller',
};
export const TYPES = Object.keys(TYPE_LABELS) as OrderType[];
export const TYPE_OPTIONS = TYPES.map((value) => ({ value, label: TYPE_LABELS[value] }));

// The API types these as plain strings; an unknown code is shown as it is.
const HOLD_REASONS: Partial<Record<string, string>> = {
  INSUFFICIENT_STOCK: 'There is not enough stock for this order.',
  PRODUCT_INACTIVE: 'A product on this order is no longer active.',
};
// No warehouse is ever named or counted (TL-32).
const SHORTAGE_REASONS: Partial<Record<string, string>> = {
  INSUFFICIENT_STOCK: 'Not enough stock',
  NOT_IN_SINGLE_WAREHOUSE: 'Cannot be shipped together',
  PRODUCT_INACTIVE: 'Product is no longer active',
};
/** The fixed seller text per staff reason code (TL-33, TL-36). */
const CANCEL_REASONS: Partial<Record<string, string>> = {
  ITEM_NOT_FOUND: 'An item could not be found',
  ITEM_DAMAGED: 'An item was damaged',
  SELLER_REQUEST: 'Cancelled at your request',
  ADDRESS_ISSUE: 'There is a problem with the recipient address',
  OTHER: 'Other reason',
};
const CANCELLED_BY: Partial<Record<string, string>> = {
  SELLER: 'You',
  WAREHOUSE_MANAGER: 'The warehouse team',
  ADMIN: 'An administrator',
};

export const holdReasonLabel = (code: string): string => HOLD_REASONS[code] ?? code;
export const shortageReasonLabel = (code: string): string => SHORTAGE_REASONS[code] ?? code;
export const cancelReasonLabel = (code: string): string => CANCEL_REASONS[code] ?? code;
export const cancelledByLabel = (role: string): string => CANCELLED_BY[role] ?? role;
