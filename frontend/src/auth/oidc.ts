import { InMemoryWebStorage, WebStorageStateStore } from 'oidc-client-ts';
import type { AuthProviderProps } from 'react-oidc-context';
import type { AppConfig } from '../config/env';
import { returnToFromState } from './returnTo';

/**
 * OIDC settings: Authorization Code + PKCE (ADR-0010). Tokens are kept in memory only; the
 * short-lived PKCE/state entries use sessionStorage so they stay with the tab.
 * `navigate` moves the router to the page the user originally requested after sign-in.
 */
export function buildOidcConfig(
  config: AppConfig,
  navigate: (path: string) => Promise<void> | void,
): AuthProviderProps {
  return {
    authority: config.oidcAuthority,
    client_id: config.oidcClientId,
    redirect_uri: config.oidcRedirectUri,
    post_logout_redirect_uri: config.oidcPostLogoutRedirectUri,
    response_type: 'code',
    scope: 'openid profile',
    userStore: new WebStorageStateStore({ store: new InMemoryWebStorage() }),
    stateStore: new WebStorageStateStore({ store: window.sessionStorage }),
    automaticSilentRenew: true,
    // Drops ?code=&state= from the URL and returns to the originally requested page.
    onSigninCallback: (user) => {
      // Not awaited: the callback is done once the user is known. If the browser rejects the target,
      // the start page is opened instead; staying on the sign-in response would load forever.
      void Promise.resolve(navigate(returnToFromState(user?.state))).catch(() => navigate('/'));
    },
  };
}
