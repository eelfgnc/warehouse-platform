import type { UserManagerSettings } from 'oidc-client-ts';
import { buildOidcConfig } from './oidc';

const base = {
  oidcAuthority: 'http://kc/realms/warehouse',
  oidcClientId: 'warehouse-spa',
  oidcRedirectUri: 'http://app/',
  oidcPostLogoutRedirectUri: 'http://app/',
};

describe('buildOidcConfig', () => {
  it('uses Authorization Code + PKCE settings from the app config', () => {
    expect(buildOidcConfig(base, vi.fn())).toMatchObject({
      authority: 'http://kc/realms/warehouse',
      client_id: 'warehouse-spa',
      redirect_uri: 'http://app/',
      response_type: 'code',
    });
  });

  it('keeps PKCE state in sessionStorage and tokens out of web storage', async () => {
    const cfg = buildOidcConfig(base, vi.fn()) as UserManagerSettings;
    await cfg.stateStore?.set('k', 'v');
    expect(window.sessionStorage.length).toBe(1);
    expect(window.localStorage.length).toBe(0);
    await cfg.userStore?.set('u', 'tok');
    expect(window.sessionStorage.length).toBe(1);
    expect(window.localStorage.length).toBe(0);
  });

  it('returns to the requested page after sign-in', () => {
    const navigate = vi.fn();
    const cfg = buildOidcConfig(base, navigate);
    cfg.onSigninCallback?.({ state: { returnTo: '/seller/x?y=1' } } as never);
    expect(navigate).toHaveBeenLastCalledWith('/seller/x?y=1');
    cfg.onSigninCallback?.({ state: { returnTo: '//evil.example' } } as never);
    expect(navigate).toHaveBeenLastCalledWith('/');
    cfg.onSigninCallback?.(undefined);
    expect(navigate).toHaveBeenLastCalledWith('/');
  });
});
