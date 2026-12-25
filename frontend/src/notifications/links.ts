import type { Role } from '../auth/roles';
import { TASKS_PATH } from '../tasks/links';
import type { Notification } from './api';

export interface NotificationLink {
  to: string;
  label: string;
}

/**
 * The screen of the linked resource, if the user has one. There is no link for resource types
 * without a screen (quarantine lot) and for types that are not known here.
 */
export function notificationLink(
  { linkResourceType, linkResourceId }: Notification,
  roles: readonly Role[],
): NotificationLink | undefined {
  if (!linkResourceType || !linkResourceId) return undefined;
  const id = encodeURIComponent(linkResourceId);
  const seller = roles.includes('SELLER');
  switch (linkResourceType) {
    // Sent to the assignee and, without a worker, to the managers of the warehouse (UC-ACTIVITY-005).
    // A task that is gone for the reader is answered by the task screen itself.
    case 'TASK':
      return roles.some((role) => role !== 'SELLER')
        ? { to: `${TASKS_PATH}/${id}`, label: 'View task' }
        : undefined;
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
    default:
      return undefined;
  }
}
