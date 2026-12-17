import { screen } from '@testing-library/react';
import { useAuth } from 'react-oidc-context';
import { Route, Routes } from 'react-router-dom';
import { AppLayout } from '../components/AppLayout';
import { fakeAuth } from '../test/auth';
import { renderWithProviders } from '../test/render';
import { isWarehousePath } from './areaPath';

vi.mock('react-oidc-context', () => ({ useAuth: vi.fn(), hasAuthParams: () => false }));

describe('isWarehousePath', () => {
  it.each([
    ['/warehouse', true],
    ['/warehouse/', true],
    ['/warehouse/tasks', true],
    ['/warehouse/manager/staff', true],
    ['/warehouse-foo', false],
    ['/warehouses', false],
    ['/seller/warehouse', false],
    ['/', false],
  ])('%s -> %s', (path, expected) => {
    expect(isWarehousePath(path)).toBe(expected);
  });
});

// 2.75rem is 44 px at the default scale; the Burger is hidden on wide screens, so it is found by label.
const burgerSize = () =>
  screen.getByLabelText<HTMLElement>('Menu').style.getPropertyValue('--burger-size');

describe('AppLayout touch sizes', () => {
  function renderLayout(path: string) {
    vi.mocked(useAuth).mockReturnValue(fakeAuth({ roles: ['ADMIN'] }));
    renderWithProviders(
      <Routes>
        <Route element={<AppLayout />}>
          <Route path="*" element={<p>content</p>} />
        </Route>
      </Routes>,
      [path],
    );
  }

  it('uses a 44 px Burger and touch NavLinks under /warehouse', () => {
    renderLayout('/warehouse/tasks');
    expect(burgerSize()).toBe('calc(2.75rem * var(--mantine-scale))');
    for (const link of screen.getAllByRole('link')) {
      expect(link.className).toContain('touchLink');
    }
  });

  it('keeps the normal sizes on /warehouse-foo', () => {
    renderLayout('/warehouse-foo');
    expect(burgerSize()).not.toContain('2.75rem');
    for (const link of screen.getAllByRole('link')) {
      expect(link.className).not.toContain('touchLink');
    }
    expect(screen.getByRole('button', { name: 'Log out' })).toHaveAttribute('data-size', 'sm');
  });
});
