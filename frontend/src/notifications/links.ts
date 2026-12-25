import type { Role } from '../auth/roles';
import type { Notification } from './api';

export interface NotificationLink {
  to: string;
  label: string;
}

/**
 * The screen of the linked resource, if the user has one. There is no link for resource types
 * without a screen (task) and for types that are not known here.
 */
export function notificationLink(
  { linkResourceType, linkResourceId }: Notification,
  roles: readonly Role[],
): NotificationLink | undefined {
  if (!linkResourceType || !linkResourceId) return undefined;
  const id = encodeURIComponent(linkResourceId);
  const seller = roles.includes('SELLER');
  switch (linkResourceType) {
    case 'SELLER_APPLICATION':
      if (roles.includes('ADMIN')) {
        return { to: `/admin/seller-applications/${id}`, label: 'View application' };
      }
      // An applicant has no role yet; an approved seller has no application screen any more.
      return roles.length === 0 ? { to: '/apply', label: 'View application' } : undefined;
    case 'INBOUND_SHIPMENT':
      return seller ? { to: `/seller/inbound-shipments/${id}`, label: 'View shipment' } : undefined;
    case 'PRODUCT':
      return seller ? { to: `/seller/products/${id}`, label: 'View product' } : undefined;
    case 'FULFILLMENT_ORDER':
      return seller ? { to: `/seller/orders/${id}`, label: 'View order' } : undefined;
    case 'QUARANTINE_LOT':
      return seller ? { to: `/seller/quarantine/${id}`, label: 'View lot' } : undefined;
    default:
      return undefined;
  }
}
