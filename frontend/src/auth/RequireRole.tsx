import { Navigate, Outlet } from 'react-router-dom';
import { Forbidden } from '../pages/Forbidden';
import { landingPath, type Role } from './roles';
import { useCurrentUser } from './useCurrentUser';

/**
 * Allows the route only for the given roles. Users without any known role see the access-denied
 * page; users with a role that does not fit this area see "not allowed" inside the app shell.
 */
export function RequireRole({ roles }: { roles: readonly Role[] }) {
  const user = useCurrentUser();
  if (user?.roles.some((r) => roles.includes(r))) return <Outlet />;
  const landing = user ? landingPath(user.roles) : null;
  return landing ? <Forbidden landingPath={landing} /> : <Navigate to="/access-denied" replace />;
}
