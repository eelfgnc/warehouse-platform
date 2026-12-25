import { useCurrentUser } from '../auth/useCurrentUser';

/** The UI only hides; the backend enforces (ADR-0008). */
export function useTaskRights() {
  const roles = useCurrentUser()?.roles ?? [];
  const admin = roles.includes('ADMIN');
  const manager = roles.includes('WAREHOUSE_MANAGER');
  return {
    /** Sees tasks of others and assigns them (UC-WAREHOUSE-027). */
    manage: admin || manager,
    /** May be an assignee and do the work; admins are not staff members (UC-WAREHOUSE-026 E6). */
    work: !admin,
    /** A worker sees only own tasks; only a manager has to be told apart from the assignee. */
    needsOwnId: !admin && manager,
  };
}
