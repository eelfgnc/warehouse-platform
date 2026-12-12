export interface AppConfig {
  oidcAuthority: string;
  oidcClientId: string;
  oidcRedirectUri: string;
  oidcPostLogoutRedirectUri: string;
}

type Env = Partial<Record<string, string | undefined>>;

/** Builds the runtime config from Vite env vars, with local-dev defaults (see .env.example). */
export function readConfig(env: Env = import.meta.env, origin = window.location.origin): AppConfig {
  return {
    oidcAuthority: env.VITE_OIDC_AUTHORITY || 'http://localhost:8180/realms/warehouse',
    oidcClientId: env.VITE_OIDC_CLIENT_ID || 'warehouse-spa',
    oidcRedirectUri: env.VITE_OIDC_REDIRECT_URI || origin + '/',
    oidcPostLogoutRedirectUri: env.VITE_OIDC_POST_LOGOUT_REDIRECT_URI || origin + '/',
  };
}
