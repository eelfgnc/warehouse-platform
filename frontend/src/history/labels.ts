/**
 * Seller wording of the audit actions (UC-ACTIVITY-002 BR-2). Which actions a seller sees is
 * configuration of the service, so an action that is not listed here can appear at any time.
 */
const ACTIONS: Partial<Record<string, string>> = {
  SELLER_PROFILE_UPDATED: 'Company profile updated',
  PRODUCT_CREATED: 'Product created',
  PRODUCT_UPDATED: 'Product details updated',
  PRODUCT_DEACTIVATED: 'Product deactivated',
  PRODUCT_REACTIVATED: 'Product reactivated',
  TRACKING_MODE_RESTORED: 'Previous tracking mode restored',
  INBOUND_SHIPMENT_SUBMITTED: 'Shipment submitted',
  INBOUND_SHIPMENT_CANCELLED: 'Shipment cancelled',
  INBOUND_RECEIPT_RECORDED: 'Shipment received',
  INSPECTION_COMPLETED: 'Inspection completed',
  PUT_AWAY_RECORDED: 'Items added to stock',
  STOCK_ADJUSTED: 'Stock quantity corrected',
  QUARANTINE_LOT_CREATED: 'Items placed in quarantine',
  QUARANTINE_DECISION_MADE: 'Decision made on quarantined items',
  QUARANTINE_DISPOSED: 'Quarantined items disposed of',
  QUARANTINE_RETURNED: 'Quarantined items sent back to you',
  LOW_STOCK_THRESHOLD_CHANGED: 'Low-stock threshold changed',
  FULFILLMENT_ORDER_CREATED: 'Order created',
  FULFILLMENT_ORDER_CANCELLED: 'Order cancelled',
  FULFILLMENT_ORDER_PUT_ON_HOLD: 'Order put on hold',
  RESERVATION_RETRIED: 'Stock reservation tried again',
  ORDER_PICKED: 'Order picked',
  ORDER_PACKED: 'Order packed',
  ORDER_SHIPPED: 'Order shipped',
  ORDER_TRACKING_CORRECTED: 'Tracking details corrected',
  RETURN_TO_SELLER_ORDER_CREATED: 'Return order created',
  ATTACHMENT_UPLOADED: 'File uploaded',
  ATTACHMENT_DELETED: 'File deleted',
};

export const actionLabel = (action: string): string => ACTIONS[action] ?? 'Other activity';

/** Actors appear as roles only (BR-3). */
const ACTORS: Partial<Record<string, string>> = {
  SELLER: 'You',
  WAREHOUSE_WORKER: 'Warehouse staff',
  WAREHOUSE_MANAGER: 'Warehouse manager',
  ADMIN: 'Administrator',
  SYSTEM: 'Automatic',
};

/** Unknown roles are left out; an actor can have no platform role at all. */
export function actorLabel(roles: string[]): string {
  const known = new Set(roles.flatMap((role) => ACTORS[role] ?? []));
  return known.size > 0 ? [...known].join(', ') : 'Not recorded';
}
