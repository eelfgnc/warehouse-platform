import { screen } from '@testing-library/react';
import { useAuth } from 'react-oidc-context';
import { describe, expect, it, vi } from 'vitest';
import { AppRoutes } from './routes';
import { fakeAuth } from './test/auth';
import { renderWithProviders } from './test/render';

vi.mock('react-oidc-context', () => ({
  useAuth: vi.fn(),
  hasAuthParams: () => false,
}));

const mockedUseAuth = vi.mocked(useAuth);
const setAuth = (a: ReturnType<typeof fakeAuth>) => mockedUseAuth.mockReturnValue(a);

describe('routing and login', () => {
  it('redirects an unauthenticated user to Keycloak login', async () => {
    const auth = fakeAuth({ authenticated: false });
    setAuth(auth);
    renderWithProviders(<AppRoutes />);
    expect(screen.getByRole('status')).toHaveTextContent('Redirecting to sign-in');
    await vi.waitFor(() => expect(auth.signinRedirect).toHaveBeenCalledTimes(1));
  });

  it('does not redirect while the OIDC client is still loading', () => {
    const auth = fakeAuth({ authenticated: false, isLoading: true });
    setAuth(auth);
    renderWithProviders(<AppRoutes />);
    expect(auth.signinRedirect).not.toHaveBeenCalled();
  });

  it('shows an error with retry when sign-in fails', async () => {
    const auth = fakeAuth({ authenticated: false, error: new Error('boom') });
    setAuth(auth);
    renderWithProviders(<AppRoutes />);
    expect(screen.getByRole('alert')).toHaveTextContent('We could not sign you in');
    screen.getByRole('button', { name: 'Sign in again' }).click();
    expect(auth.signinRedirect).toHaveBeenCalled();
  });

  it.each([
    [['SELLER'], 'Seller area'],
    [['WAREHOUSE_WORKER'], 'Warehouse worker area'],
    [['WAREHOUSE_MANAGER'], 'Warehouse manager area'],
    [['ADMIN'], 'Admin area'],
    [['SELLER', 'ADMIN'], 'Admin area'],
  ])('lands roles %j in %s', async (roles, heading) => {
    setAuth(fakeAuth({ roles }));
    renderWithProviders(<AppRoutes />);
    expect(await screen.findByRole('heading', { name: heading })).toBeInTheDocument();
  });

  it.each([[[]], [['UNKNOWN_ROLE']]])('shows access denied for roles %j', async (roles) => {
    setAuth(fakeAuth({ roles }));
    renderWithProviders(<AppRoutes />);
    expect(await screen.findByRole('heading', { name: 'Access denied' })).toBeInTheDocument();
  });

  it('denies a seller access to the admin area', async () => {
    setAuth(fakeAuth({ roles: ['SELLER'] }));
    renderWithProviders(<AppRoutes />, ['/admin']);
    expect(await screen.findByRole('heading', { name: 'Access denied' })).toBeInTheDocument();
  });

  it('lets a manager open the worker area and shows only permitted navigation', async () => {
    setAuth(fakeAuth({ roles: ['WAREHOUSE_MANAGER'] }));
    renderWithProviders(<AppRoutes />, ['/warehouse']);
    expect(await screen.findByRole('heading', { name: 'Warehouse worker area' })).toBeVisible();
    const nav = screen.getByRole('navigation', { name: 'Main navigation' });
    expect(nav).toHaveTextContent('Warehouse manager');
    expect(nav).not.toHaveTextContent('Seller');
    expect(nav).not.toHaveTextContent('Admin');
  });

  it('logs out through Keycloak', async () => {
    const auth = fakeAuth({ roles: ['SELLER'] });
    setAuth(auth);
    renderWithProviders(<AppRoutes />);
    (await screen.findByRole('button', { name: 'Log out' })).click();
    expect(auth.signoutRedirect).toHaveBeenCalled();
    expect(screen.getByText('Jane Doe')).toBeInTheDocument();
  });

  it('shows a not-found page for unknown routes', async () => {
    setAuth(fakeAuth({ roles: ['SELLER'] }));
    renderWithProviders(<AppRoutes />, ['/nope']);
    expect(await screen.findByText('Page not found')).toBeInTheDocument();
  });

  it.each([
    ['WAREHOUSE_WORKER', '/warehouse/manager'],
    ['WAREHOUSE_WORKER', '/admin'],
    ['WAREHOUSE_MANAGER', '/admin'],
    ['WAREHOUSE_MANAGER', '/seller'],
    ['ADMIN', '/seller'],
  ])('denies %s access to %s', async (role, path) => {
    setAuth(fakeAuth({ roles: [role] }));
    renderWithProviders(<AppRoutes />, [path]);
    expect(await screen.findByRole('heading', { name: 'Access denied' })).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Go to your area' })).toBeInTheDocument();
  });

  it.each([
    ['ADMIN', '/warehouse/manager', 'Warehouse manager area'],
    ['ADMIN', '/warehouse', 'Warehouse worker area'],
    ['WAREHOUSE_MANAGER', '/warehouse/manager', 'Warehouse manager area'],
    ['WAREHOUSE_WORKER', '/warehouse', 'Warehouse worker area'],
  ])('lets %s open %s', async (role, path, heading) => {
    setAuth(fakeAuth({ roles: [role] }));
    renderWithProviders(<AppRoutes />, [path]);
    expect(await screen.findByRole('heading', { name: heading })).toBeVisible();
  });

  it('ignores Keycloak default roles and lands a seller in the seller area', async () => {
    setAuth(
      fakeAuth({
        roles: ['default-roles-warehouse', 'offline_access', 'uma_authorization', 'SELLER'],
      }),
    );
    renderWithProviders(<AppRoutes />);
    expect(await screen.findByRole('heading', { name: 'Seller area' })).toBeInTheDocument();
  });

  it('sends a user with only Keycloak default roles to access denied', async () => {
    setAuth(fakeAuth({ roles: ['default-roles-warehouse', 'offline_access'] }));
    renderWithProviders(<AppRoutes />, ['/seller']);
    expect(await screen.findByText(/has no role for this application/)).toBeInTheDocument();
  });

  it('remembers the requested page when redirecting to login', async () => {
    const auth = fakeAuth({ authenticated: false });
    setAuth(auth);
    renderWithProviders(<AppRoutes />, ['/warehouse/tasks?x=1']);
    await vi.waitFor(() =>
      expect(auth.signinRedirect).toHaveBeenCalledWith({
        state: { returnTo: '/warehouse/tasks?x=1' },
      }),
    );
  });

  it('removes the stale user and signs in again when silent renew fails', async () => {
    const error = Object.assign(new Error('Session not active'), { source: 'renewSilent' });
    const auth = fakeAuth({ roles: ['SELLER'], error });
    setAuth(auth);
    renderWithProviders(<AppRoutes />, ['/seller']);
    await vi.waitFor(() => expect(auth.signinRedirect).toHaveBeenCalledTimes(1));
    expect(auth.removeUser).toHaveBeenCalledTimes(1);
    expect(screen.queryByText('Session not active')).not.toBeInTheDocument();
    expect(screen.queryByRole('alert')).not.toBeInTheDocument();
  });

  it('shows a generic message, not the library error, when the sign-in callback fails', () => {
    const error = Object.assign(new Error('invalid_grant: raw detail'), {
      source: 'signinCallback',
    });
    setAuth(fakeAuth({ authenticated: false, error }));
    renderWithProviders(<AppRoutes />);
    expect(screen.getByRole('alert')).toHaveTextContent('We could not sign you in');
    expect(screen.queryByText(/raw detail/)).not.toBeInTheDocument();
  });

  it('uses large shell controls under /warehouse only', async () => {
    setAuth(fakeAuth({ roles: ['WAREHOUSE_WORKER'] }));
    const { unmount } = renderWithProviders(<AppRoutes />, ['/warehouse']);
    expect(await screen.findByRole('button', { name: 'Log out' })).toHaveAttribute(
      'data-size',
      'lg',
    );
    unmount();
    setAuth(fakeAuth({ roles: ['SELLER'] }));
    renderWithProviders(<AppRoutes />, ['/seller']);
    expect(await screen.findByRole('button', { name: 'Log out' })).toHaveAttribute(
      'data-size',
      'sm',
    );
  });

  it('does not store OIDC response params as return target on retry', async () => {
    const auth = fakeAuth({
      authenticated: false,
      error: Object.assign(new Error('x'), { source: 'signinCallback' }),
    });
    setAuth(auth);
    renderWithProviders(<AppRoutes />, ['/?code=x&state=y']);
    screen.getByRole('button', { name: 'Sign in again' }).click();
    expect(auth.signinRedirect).toHaveBeenCalledWith({ state: { returnTo: '/' } });
  });
});
