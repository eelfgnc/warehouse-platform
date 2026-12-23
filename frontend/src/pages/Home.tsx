import { Navigate } from 'react-router-dom';
import { landingPath } from '../auth/roles';
import { useCurrentUser } from '../auth/useCurrentUser';

/** Sends the signed-in user to the area matching their role, or to the applicant area without one. */
export function Home() {
  const user = useCurrentUser();
  return <Navigate to={(user && landingPath(user.roles)) ?? '/apply'} replace />;
}
