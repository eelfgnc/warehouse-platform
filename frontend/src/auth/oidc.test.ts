import { buildOidcConfig } from './oidc';

describe('buildOidcConfig', () => {
  it('uses Authorization Code + PKCE settings from the app config', () => {
    const cfg = buildOidcConfig({
      oidcAuthority: 'http://kc/realms/warehouse',
      oidcClientId: 'warehouse-spa',
      oidcRedirectUri: 'http://app/',
      oidcPostLogoutRedirectUri: 'http://app/',
    });
    expect(cfg).toMatchObject({
      authority: 'http://kc/realms/warehouse',
      client_id: 'warehouse-spa',
      redirect_uri: 'http://app/',
      response_type: 'code',
    });
  });

  it('cleans the callback params from the URL', () => {
    window.history.pushState({}, '', '/?code=1&state=2');
    buildOidcConfig({
      oidcAuthority: 'a',
      oidcClientId: 'b',
      oidcRedirectUri: 'c',
      oidcPostLogoutRedirectUri: 'd',
    }).onSigninCallback?.(undefined);
    expect(window.location.search).toBe('');
  });
});
