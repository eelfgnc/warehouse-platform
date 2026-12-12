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
    expect(screen.getByRole('alert')).toHaveTextContent('boom');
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
});
