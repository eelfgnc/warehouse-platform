import { Navigate, Outlet } from 'react-router-dom';
import type { Role } from './roles';
import { useCurrentUser } from './useCurrentUser';

/** Allows the route only for the given roles; everyone else sees the access-denied page. */
export function RequireRole({ roles }: { roles: readonly Role[] }) {
  const user = useCurrentUser();
  const allowed = user?.roles.some((r) => roles.includes(r)) ?? false;
  return allowed ? <Outlet /> : <Navigate to="/access-denied" replace />;
}
