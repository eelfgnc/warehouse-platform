import { useCurrentUser } from '../auth/useCurrentUser';
import type { StaffOrder } from './staffTypes';

export const STAFF_ORDERS_PATH = '/warehouse/orders';

/**
 * UC-FULFILLMENT-003 BR-1 to BR-4: only standard orders that are not picked yet. Managers cancel
 * until then; only admins reach the orders that have no warehouse yet. The backend enforces.
 */
export function useCanCancelOrder(order: StaffOrder): boolean {
  const roles = useCurrentUser()?.roles ?? [];
  if (order.type !== 'STANDARD') return false;
  const withWarehouse = order.status === 'READY_FOR_PICKING' || order.status === 'PICKING';
  if (roles.includes('ADMIN')) {
    return withWarehouse || order.status === 'AWAITING_RESERVATION' || order.status === 'ON_HOLD';
  }
  return roles.includes('WAREHOUSE_MANAGER') && withWarehouse;
}

/**
 * UC-FULFILLMENT-014 BR-2, BR-7: managers and admins, shipped standard orders. A manager only gets
 * to see orders of the own warehouses.
 */
export function useCanCorrectTracking(order: StaffOrder): boolean {
  const roles = useCurrentUser()?.roles ?? [];
  if (order.type !== 'STANDARD' || order.status !== 'SHIPPED') return false;
  return roles.includes('ADMIN') || roles.includes('WAREHOUSE_MANAGER');
}
