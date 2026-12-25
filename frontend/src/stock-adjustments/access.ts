import { useCurrentUser } from '../auth/useCurrentUser';

/**
 * UC-INVENTORY-008/009: only managers adjust stock. Admins read the adjustments
 * (UC-INVENTORY-010), workers see neither. The UI only hides; the backend enforces.
 */
export const ADJUSTERS = ['WAREHOUSE_MANAGER'] as const;

export function useCanAdjustStock(): boolean {
  const roles = useCurrentUser()?.roles ?? [];
  return ADJUSTERS.some((role) => roles.includes(role));
}
