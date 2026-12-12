import { useEffect } from 'react';
import { Outlet } from 'react-router-dom';
import { hasAuthParams, useAuth } from 'react-oidc-context';
import { ErrorState } from '../components/ErrorState';
import { LoadingState } from '../components/LoadingState';

/** Redirects unauthenticated users to the Keycloak login; renders children once signed in. */
export function RequireAuth() {
  const auth = useAuth();
  const needsLogin =
    !auth.isAuthenticated && !auth.isLoading && !auth.activeNavigator && !auth.error;

  useEffect(() => {
    if (needsLogin && !hasAuthParams()) {
      void auth.signinRedirect();
    }
  }, [needsLogin, auth]);

  if (auth.error) {
    return (
      <ErrorState
        title="Sign-in failed"
        message={auth.error.message}
        onRetry={() => void auth.signinRedirect()}
        retryLabel="Sign in again"
      />
    );
  }
  if (!auth.isAuthenticated) return <LoadingState label="Redirecting to sign-in..." />;
  return <Outlet />;
}
