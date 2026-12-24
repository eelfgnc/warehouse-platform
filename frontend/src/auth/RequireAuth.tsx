import { useEffect, useRef } from 'react';
import { Outlet, useLocation } from 'react-router-dom';
import { hasAuthParams, useAuth } from 'react-oidc-context';
import { buildReturnTo, isSignInResponse, returnToFromError } from './returnTo';
import { ErrorState } from '../components/ErrorState';
import { LoadingState } from '../components/LoadingState';
import { Welcome } from '../pages/Welcome';

/**
 * Redirects unauthenticated users to the Keycloak login (remembering the requested page) and
 * renders children once signed in. On the start page visitors see a welcome page instead. A failed
 * silent renew (expired or revoked session, network blip) drops the stale user and signs in again
 * instead of freezing the app.
 */
export function RequireAuth() {
  const auth = useAuth();
  const location = useLocation();
  const renewFailed = auth.error?.source === 'renewSilent';
  const needsLogin =
    !auth.isAuthenticated && !auth.isLoading && !auth.activeNavigator && !auth.error;
  // The start page lets visitors choose between signing in and registering.
  const welcome = needsLogin && location.pathname === '/' && !hasAuthParams();
  const redirecting = useRef(false);

  const signIn = () => {
    // After a failed attempt the address is still the sign-in response (`/?error=...`), so the
    // requested page is only known from the error.
    const returnTo = isSignInResponse(location)
      ? returnToFromError(auth.error)
      : buildReturnTo(location.pathname, location.search);
    return auth.signinRedirect({ state: { returnTo } });
  };

  useEffect(() => {
    if (redirecting.current) return;
    if (renewFailed) {
      redirecting.current = true;
      void auth.removeUser().then(signIn);
    } else if (needsLogin && !welcome && !hasAuthParams()) {
      redirecting.current = true;
      void signIn();
    }
    // Deliberately not depending on `auth`/`signIn`: they change identity on every render, and the
    // redirect must fire once per state transition (guarded by the `redirecting` ref).
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [needsLogin, welcome, renewFailed]);

  if (auth.error && !renewFailed) {
    return (
      <ErrorState
        title="Sign-in failed"
        message="We could not sign you in. Please try again."
        onRetry={() => void signIn()}
        retryLabel="Sign in again"
      />
    );
  }
  if (welcome) return <Welcome />;
  if (!auth.isAuthenticated || renewFailed) {
    return <LoadingState label="Redirecting to sign-in..." />;
  }
  return <Outlet />;
}
