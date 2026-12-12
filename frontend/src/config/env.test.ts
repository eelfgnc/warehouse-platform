import { readConfig } from './env';

describe('readConfig', () => {
  it('falls back to local-dev defaults', () => {
    expect(readConfig({}, 'http://localhost:5173')).toEqual({
      oidcAuthority: 'http://localhost:8180/realms/warehouse',
      oidcClientId: 'warehouse-spa',
      oidcRedirectUri: 'http://localhost:5173/',
      oidcPostLogoutRedirectUri: 'http://localhost:5173/',
    });
  });

  it('prefers Vite env vars', () => {
    const cfg = readConfig({
      VITE_OIDC_AUTHORITY: 'https://id/realms/x',
      VITE_OIDC_CLIENT_ID: 'spa',
      VITE_OIDC_REDIRECT_URI: 'https://app/cb',
    });
    expect(cfg.oidcAuthority).toBe('https://id/realms/x');
    expect(cfg.oidcClientId).toBe('spa');
    expect(cfg.oidcRedirectUri).toBe('https://app/cb');
  });
});
