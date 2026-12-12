import { areasFor, knownRoles, landingPath } from './roles';

describe('roles', () => {
  it('filters unknown roles and non-arrays', () => {
    expect(knownRoles(['SELLER', 'foo', 3])).toEqual(['SELLER']);
    expect(knownRoles('SELLER')).toEqual([]);
    expect(knownRoles(undefined)).toEqual([]);
  });

  it('picks the highest-privilege landing area', () => {
    expect(landingPath(['SELLER', 'WAREHOUSE_WORKER'])).toBe('/warehouse');
    expect(landingPath(['WAREHOUSE_MANAGER', 'WAREHOUSE_WORKER'])).toBe('/warehouse/manager');
    expect(landingPath(['ADMIN', 'SELLER'])).toBe('/admin');
    expect(landingPath([])).toBeNull();
  });

  it('lists areas by role', () => {
    expect(areasFor(['SELLER']).map((a) => a.id)).toEqual(['seller']);
    expect(areasFor(['ADMIN']).map((a) => a.id)).toEqual(['admin', 'manager', 'warehouse']);
  });
});
