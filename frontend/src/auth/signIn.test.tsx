import { cleanup, render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { OidcClient, User, UserManager, type UserManagerSettings } from 'oidc-client-ts';
import { StrictMode } from 'react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { readConfig } from '../config/env';
import { fakeJwt } from '../test/auth';
import { buildOidcConfig } from './oidc';

/**
 * The whole app coming back from the sign-in: real AuthProvider, router and OIDC settings. Only the
 * code exchange is replaced; like the library it stores the user and announces it (`userLoaded`)
 * before the app's sign-in callback runs.
 */
async function returnFromSignIn(roles: string[], returnTo: string) {
  vi.spyOn(UserManager.prototype, 'signinCallback').mockImplementation(async function (
    this: UserManager,
  ) {
    const user = new User({
      access_token: fakeJwt({ roles, seller_id: 's-1' }),
      token_type: 'Bearer',
      profile: { sub: 'u-1', name: 'Jane Doe', iss: 'kc', aud: 'spa', exp: 0, iat: 0 },
      expires_at: Math.floor(Date.now() / 1000) + 3600,
      userState: { returnTo },
    });
    await this.storeUser(user);
    await this.events.load(user);
    return user;
  });
  await openApp('/?code=abc&state=xyz');
}

/** Loads the app at `url`, like a fresh page load. */
async function openApp(url: string) {
  window.history.replaceState(null, '', url);
  // the router reads the address when the module is loaded
  vi.resetModules();
  const { App } = await import('../App');
  render(
    <StrictMode>
      <App />
    </StrictMode>,
  );
}

const address = () => window.location.pathname + window.location.search;

describe('return from sign-in', () => {
  beforeEach(() => {
    // the pages load data; it is not what is checked here
    vi.stubGlobal('fetch', () => new Promise<Response>(() => {}));
  });
  afterEach(() => {
    cleanup();
    vi.unstubAllGlobals();
    vi.restoreAllMocks();
  });

  it.each([
    ['SELLER', '/seller/products?status=ACTIVE', 'Products'],
    ['WAREHOUSE_WORKER', '/warehouse/products?q=mug', 'Products'],
    ['WAREHOUSE_MANAGER', '/warehouse/products', 'Products'],
    ['ADMIN', '/admin/seller-applications?status=PENDING', 'Seller applications'],
    ['ADMIN', '/admin/warehouses?page=2', 'Warehouses'],
    ['SELLER', '/seller/inbound-shipments?status=DRAFT', 'Inbound shipments'],
    ['SELLER', '/admin/warehouses', 'Access denied'],
  ])('opens the page %s asked for: %s', async (role, path, heading) => {
    await returnFromSignIn([role], path);
    expect(await screen.findByRole('heading', { name: heading })).toBeInTheDocument();
    expect(address()).toBe(path);
  });

  it('opens the shipment a seller asked for', async () => {
    const fetch = vi.fn<(request: Request) => Promise<Response>>(() => new Promise(() => {}));
    vi.stubGlobal('fetch', fetch);
    await returnFromSignIn(['SELLER'], '/seller/inbound-shipments/sh-1');
    await vi.waitFor(() =>
      expect(fetch.mock.calls.map(([request]) => request.url)).toEqual(
        expect.arrayContaining([expect.stringContaining('/inbound-shipments/sh-1')]),
      ),
    );
    expect(address()).toBe('/seller/inbound-shipments/sh-1');
  });

  it.each([
    ['SELLER', '/seller', 'Seller area'],
    ['WAREHOUSE_WORKER', '/warehouse', 'Warehouse worker area'],
    ['WAREHOUSE_MANAGER', '/warehouse/manager', 'Warehouse manager area'],
    ['ADMIN', '/admin', 'Admin area'],
  ])('leads %s from / to %s', async (role, path, heading) => {
    await returnFromSignIn([role], '/');
    expect(await screen.findByRole('heading', { name: heading })).toBeInTheDocument();
    expect(address()).toBe(path);
  });

  it.each(['/', '/seller/products', '/apply'])(
    'sends an applicant without a role from %s to the application',
    async (path) => {
      await returnFromSignIn([], path);
      await vi.waitFor(() => expect(address()).toBe('/apply'));
    },
  );

  it('leaves the loading screen when the browser rejects the navigation', async () => {
    const replaceState = window.history.replaceState.bind(window.history);
    vi.spyOn(window.history, 'replaceState').mockImplementation((data, unused, url) => {
      if (String(url).startsWith('/seller/products')) {
        throw new DOMException('rejected', 'SecurityError');
      }
      replaceState(data, unused, url);
    });
    await returnFromSignIn(['SELLER'], '/seller/products');
    expect(await screen.findByRole('heading', { name: 'Seller area' })).toBeInTheDocument();
    expect(address()).toBe('/seller');
  });

  it('ignores a return target outside the app', async () => {
    await returnFromSignIn(['SELLER'], '//evil.example/x');
    expect(await screen.findByRole('heading', { name: 'Seller area' })).toBeInTheDocument();
    expect(window.location.origin + address()).toBe(window.origin + '/seller');
  });
});

/**
 * Nothing of oidc-client-ts is replaced here: it stores the sign-in state, reads the response and
 * exchanges the code. Only the network and the redirect away from the app are stubbed.
 */
describe('failed sign-in', () => {
  const config = readConfig();
  const issuer = config.oidcAuthority;
  const settings = buildOidcConfig(config, () => {}) as UserManagerSettings;
  const deepLink = '/seller/products?status=ACTIVE';
  let tokenRequests = 0;

  const json = (body: unknown) =>
    Promise.resolve(
      new Response(JSON.stringify(body), { headers: { 'Content-Type': 'application/json' } }),
    );

  beforeEach(() => {
    tokenRequests = 0;
    vi.stubGlobal('fetch', (input: string | URL | Request) => {
      const url = input instanceof Request ? input.url : String(input);
      if (url === `${issuer}/.well-known/openid-configuration`) {
        return json({
          issuer,
          authorization_endpoint: `${issuer}/auth`,
          token_endpoint: `${issuer}/token`,
        });
      }
      if (url === `${issuer}/token`) {
        tokenRequests += 1;
        const now = Math.floor(Date.now() / 1000);
        return json({
          access_token: fakeJwt({ roles: ['SELLER'], seller_id: 's-1' }),
          id_token: fakeJwt({
            iss: issuer,
            sub: 'u-1',
            aud: config.oidcClientId,
            iat: now,
            exp: now + 3600,
          }),
          token_type: 'Bearer',
          expires_in: 3600,
        });
      }
      return new Promise<Response>(() => {});
    });
  });
  afterEach(() => {
    cleanup();
    window.sessionStorage.clear();
    vi.unstubAllGlobals();
    vi.restoreAllMocks();
  });

  /** Stores a sign-in state like a redirect to Keycloak does and returns its id. */
  async function startSignIn(state: unknown) {
    const request = await new OidcClient(settings).createSigninRequest({
      state,
      request_type: 'si:r',
    });
    return new URL(request.url).searchParams.get('state') as string;
  }

  const spyOnRedirect = () =>
    vi.spyOn(UserManager.prototype, 'signinRedirect').mockResolvedValue(undefined);

  const signInAgain = async () =>
    userEvent.click(await screen.findByRole('button', { name: 'Sign in again' }));

  it('opens the requested page after a successful second attempt', async () => {
    const redirect = spyOnRedirect();
    const first = await startSignIn({ returnTo: deepLink });
    await openApp(`/?error=access_denied&state=${first}`);
    await signInAgain();
    expect(redirect).toHaveBeenCalledExactlyOnceWith({ state: { returnTo: deepLink } });

    cleanup();
    const second = await startSignIn(redirect.mock.calls[0]?.[0]?.state);
    await openApp(`/?code=abc&state=${second}`);
    expect(await screen.findByRole('heading', { name: 'Products' })).toBeInTheDocument();
    expect(address()).toBe(deepLink);
    expect(tokenRequests).toBe(1);
  });

  it('keeps the requested page when the redirect of the second attempt fails too', async () => {
    const redirect = spyOnRedirect().mockRejectedValueOnce(new Error('offline'));
    const state = await startSignIn({ returnTo: deepLink });
    await openApp(`/?error=access_denied&state=${state}`);
    await signInAgain();
    await signInAgain();
    expect(redirect).toHaveBeenCalledTimes(2);
    expect(redirect).toHaveBeenLastCalledWith({ state: { returnTo: deepLink } });
  });

  it.each([
    ['an unknown state', undefined],
    ['no return target', { other: 1 }],
    ['a target outside the app', { returnTo: '//evil.example/x' }],
  ])('leads to the start page with %s', async (_, data) => {
    const redirect = spyOnRedirect();
    const state = data ? await startSignIn(data) : 'unknown';
    await openApp(`/?error=access_denied&state=${state}`);
    await signInAgain();
    expect(redirect).toHaveBeenCalledExactlyOnceWith({ state: { returnTo: '/' } });
  });
});
