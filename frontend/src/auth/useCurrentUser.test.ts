import { renderHook } from '@testing-library/react';
import { useAuth } from 'react-oidc-context';
import { fakeAuth } from '../test/auth';
import { useCurrentUser } from './useCurrentUser';

vi.mock('react-oidc-context', () => ({ useAuth: vi.fn() }));
const mockedUseAuth = vi.mocked(useAuth);

describe('useCurrentUser', () => {
  it('returns null when signed out', () => {
    mockedUseAuth.mockReturnValue(fakeAuth({ authenticated: false }));
    expect(renderHook(() => useCurrentUser()).result.current).toBeNull();
  });

  it('parses a Keycloak-shaped token', () => {
    mockedUseAuth.mockReturnValue(
      fakeAuth({
        roles: ['default-roles-warehouse', 'offline_access', 'uma_authorization', 'SELLER'],
        claims: { seller_id: 'seller-7', warehouse_ids: ['w1', 5, 'w2', null] },
      }),
    );
    const user = renderHook(() => useCurrentUser()).result.current;
    expect(user).toMatchObject({
      name: 'Jane Doe',
      roles: ['SELLER'],
      sellerId: 'seller-7',
      warehouseIds: ['w1', 'w2'],
    });
  });

  it('tolerates missing seller_id and warehouse_ids', () => {
    mockedUseAuth.mockReturnValue(
      fakeAuth({ roles: ['ADMIN'], claims: { seller_id: undefined, warehouse_ids: 'w1' } }),
    );
    const user = renderHook(() => useCurrentUser()).result.current;
    expect(user?.sellerId).toBeUndefined();
    expect(user?.warehouseIds).toEqual([]);
  });
});
