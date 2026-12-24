import type { Role } from '../auth/roles';

export const NOTIFICATIONS_PATH = '/notifications';
/** The same page inside the warehouse screens, so it gets their touch-friendly sizes. */
export const WAREHOUSE_NOTIFICATIONS_PATH = '/warehouse/notifications';

export function notificationsPath(touch: boolean, roles: readonly Role[]): string {
  const staff = roles.some((role) => role !== 'SELLER');
  return touch && staff ? WAREHOUSE_NOTIFICATIONS_PATH : NOTIFICATIONS_PATH;
}
