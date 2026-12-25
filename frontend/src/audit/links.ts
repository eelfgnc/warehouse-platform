import type { Role } from '../auth/roles';
import { STAFF_SHIPMENTS_PATH } from '../inbound/access';
import { STAFF_ORDERS_PATH } from '../orders/staffAccess';
import { ADMIN_SELLERS_PATH, STAFF_SELLERS_PATH } from '../sellers/paths';
import { ADMIN_STAFF_PATH, MANAGER_STAFF_PATH } from '../staff/paths';
import { WAREHOUSES_PATH } from '../warehouses/api';

// anything else could point the link somewhere else than the screen of the resource
const UUID = /^[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}$/i;

/** The screen of a resource, only where one exists for the role of the caller. */
export function resourcePath(type: string, id: string, roles: readonly Role[]): string | undefined {
  if (!UUID.test(id)) return undefined;
  const admin = roles.includes('ADMIN');
  const bases: Record<string, string | undefined> = {
    FULFILLMENT_ORDER: STAFF_ORDERS_PATH,
    INBOUND_SHIPMENT: STAFF_SHIPMENTS_PATH,
    LOCATION: '/warehouse/locations',
    PRODUCT: '/warehouse/products',
    SELLER: admin ? ADMIN_SELLERS_PATH : STAFF_SELLERS_PATH,
    SELLER_APPLICATION: admin ? '/admin/seller-applications' : undefined,
    STAFF_MEMBER: admin ? ADMIN_STAFF_PATH : MANAGER_STAFF_PATH,
    WAREHOUSE: admin ? WAREHOUSES_PATH : undefined,
  };
  // own keys only: a type such as `constructor` must not find something of Object
  const base = Object.hasOwn(bases, type) ? bases[type] : undefined;
  return base && `${base}/${id}`;
}
