import { useCurrentUser } from '../auth/useCurrentUser';

export const STAFF_SHIPMENTS_PATH = '/warehouse/inbound-shipments';
/** UC-INBOUND-008 to 010: an admin may view and cancel, but not receive, inspect or put away. */
export const RECEIVERS = ['WAREHOUSE_WORKER', 'WAREHOUSE_MANAGER'] as const;
/** UC-INBOUND-005 */
const CANCELLERS = ['WAREHOUSE_MANAGER', 'ADMIN'] as const;

/** The UI only hides; the backend enforces (ADR-0008). */
export function useStaffShipmentRights() {
  const roles = useCurrentUser()?.roles ?? [];
  return {
    receive: RECEIVERS.some((role) => roles.includes(role)),
    inspect: RECEIVERS.some((role) => roles.includes(role)),
    putAway: RECEIVERS.some((role) => roles.includes(role)),
    cancel: CANCELLERS.some((role) => roles.includes(role)),
  };
}
