import { useCurrentUser } from '../auth/useCurrentUser';
import type { LotStatus } from './types';

/** UC-INVENTORY-007: an admin only looks. The UI only hides; the backend enforces (ADR-0008). */
export function useCanRecordDisposal(): boolean {
  const roles = useCurrentUser()?.roles ?? [];
  return roles.includes('WAREHOUSE_WORKER') || roles.includes('WAREHOUSE_MANAGER');
}

/**
 * What the list shows until a status is chosen: a manager watches the lots that wait for the seller
 * (UC-INVENTORY-005 A2), a worker the lots to dispose of, an admin everything.
 */
export function useDefaultLotStatus(): LotStatus | 'ALL' {
  const roles = useCurrentUser()?.roles ?? [];
  if (roles.includes('ADMIN')) return 'ALL';
  return roles.includes('WAREHOUSE_MANAGER') ? 'AWAITING_DECISION' : 'DISPOSAL_REQUESTED';
}
