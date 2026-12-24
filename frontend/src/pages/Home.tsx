import { hasAuthParams } from 'react-oidc-context';
import { Navigate, useLocation } from 'react-router-dom';
import { landingPath } from '../auth/roles';
import { useCurrentUser } from '../auth/useCurrentUser';
import { LoadingState } from '../components/LoadingState';

/** Sends the signed-in user to the area matching their role, or to the applicant area without one. */
export function Home() {
  const user = useCurrentUser();
  const location = useLocation();
  // The sign-in returns to `/?code=...`, and the user is known before the sign-in callback has moved
  // on to the requested page. Redirecting now would override that page. The router's location, not the
  // address bar, is checked: the address changes before this page is left.
  if (hasAuthParams(location as unknown as Location)) return <LoadingState />;
  return <Navigate to={(user && landingPath(user.roles)) ?? '/apply'} replace />;
}
