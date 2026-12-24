import { cleanup, render, screen } from '@testing-library/react';
import { User, UserManager } from 'oidc-client-ts';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { fakeJwt } from '../test/auth';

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
  window.history.replaceState(null, '', '/?code=abc&state=xyz');
  // the router reads the address when the module is loaded
  vi.resetModules();
  const { App } = await import('../App');
  render(<App />);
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
    ['SELLER', '/admin/warehouses', 'Access denied'],
  ])('opens the page %s asked for: %s', async (role, path, heading) => {
    await returnFromSignIn([role], path);
    expect(await screen.findByRole('heading', { name: heading })).toBeInTheDocument();
    expect(address()).toBe(path);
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

  it('ignores a return target outside the app', async () => {
    await returnFromSignIn(['SELLER'], '//evil.example/x');
    expect(await screen.findByRole('heading', { name: 'Seller area' })).toBeInTheDocument();
    expect(window.location.origin + address()).toBe(window.origin + '/seller');
  });
});
