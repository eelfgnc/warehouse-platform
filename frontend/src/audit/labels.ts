/**
 * Actions and resource types are plain strings of the services and new ones appear without the UI
 * knowing them, so every code is turned into words by the same rule instead of a table.
 */
export function humanize(code: string): string {
  const words = code
    .replace(/([a-z0-9])([A-Z])/g, '$1 $2')
    .replace(/_+/g, ' ')
    .trim()
    .toLowerCase();
  return words ? words.charAt(0).toUpperCase() + words.slice(1) : code;
}

/** The actions the services document today: the suggestions of the filter. */
export const KNOWN_ACTIONS = [
  'ATTACHMENT_DELETED',
  'ATTACHMENT_UPLOADED',
  'DEFAULT_INBOUND_WAREHOUSE_CHANGED',
  'FULFILLMENT_ORDER_CANCELLED',
  'FULFILLMENT_ORDER_CREATED',
  'FULFILLMENT_ORDER_PUT_ON_HOLD',
  'INBOUND_RECEIPT_RECORDED',
  'INBOUND_SHIPMENT_CANCELLED',
  'INBOUND_SHIPMENT_SUBMITTED',
  'INSPECTION_COMPLETED',
  'INVENTORY_RESERVED',
  'LOCATION_CREATED',
  'LOCATION_DEACTIVATED',
  'LOCATION_REACTIVATED',
  'LOCATION_UPDATED',
  'LOW_STOCK_THRESHOLD_CHANGED',
  'ORDER_PACKED',
  'ORDER_PICKED',
  'ORDER_SHIPPED',
  'ORDER_TRACKING_CORRECTED',
  'PRODUCT_CREATED',
  'PRODUCT_DEACTIVATED',
  'PRODUCT_REACTIVATED',
  'PRODUCT_UPDATED',
  'PUT_AWAY_RECORDED',
  'QUARANTINE_DECISION_MADE',
  'QUARANTINE_DISPOSED',
  'QUARANTINE_LOT_CREATED',
  'QUARANTINE_RETURNED',
  'RESERVATION_FAILED',
  'RESERVATION_RELEASED',
  'RESERVATION_RETRIED',
  'RETURN_TO_SELLER_ORDER_CREATED',
  'SELLER_APPLICATION_APPROVED',
  'SELLER_APPLICATION_REJECTED',
  'SELLER_APPLICATION_SUBMITTED',
  'SELLER_PROFILE_UPDATED',
  'SELLER_PROVISIONING_FAILED',
  'SELLER_PROVISIONING_RETRIED',
  'STAFF_ABSENCE_RECORDED',
  'STAFF_ABSENCE_REMOVED',
  'STAFF_ATTACHMENT_DELETED',
  'STAFF_ATTACHMENT_UPLOADED',
  'STAFF_KEYCLOAK_SYNC_FAILED',
  'STAFF_MEMBERSHIP_CHANGED',
  'STAFF_MEMBER_CREATED',
  'STAFF_MEMBER_DEACTIVATED',
  'STAFF_MEMBER_REACTIVATED',
  'STAFF_MEMBER_UPDATED',
  'STAFF_PASSWORD_RESET',
  'STAFF_PROVISIONING_RETRIED',
  'STAFF_ROLE_CHANGED',
  'STOCK_ADJUSTED',
  'STOCK_MOVED',
  'TASK_REASSIGNED',
  'TRACKING_MODE_RESTORED',
  'WAREHOUSE_CREATED',
  'WAREHOUSE_DEACTIVATED',
  'WAREHOUSE_REACTIVATED',
  'WAREHOUSE_UPDATED',
];

export const KNOWN_RESOURCE_TYPES = [
  'ATTACHMENT',
  'FULFILLMENT_ORDER',
  'INBOUND_SHIPMENT',
  'LOCATION',
  'PRODUCT',
  'QUARANTINE_LOT',
  'SELLER',
  'SELLER_APPLICATION',
  'STAFF_MEMBER',
  'TASK',
  'WAREHOUSE',
];

/** Date and time to the second: entries of one operation are often seconds apart. */
export const formatTimestamp = (iso: string): string =>
  new Date(iso).toLocaleString('en-US', { dateStyle: 'medium', timeStyle: 'medium' });

/** IDs start with their time of creation and look alike there; the end tells them apart. */
export const shortId = (id: string): string => (id.length > 12 ? `...${id.slice(-8)}` : id);
