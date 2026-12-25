import { screen, within } from '@testing-library/react';
import { useAuth } from 'react-oidc-context';
import { Route, Routes } from 'react-router-dom';
import { describe, expect, it, vi } from 'vitest';
import { fakeAuth } from '../test/auth';
import { renderWithProviders } from '../test/render';
import { AppLayout } from './AppLayout';

vi.mock('react-oidc-context', () => ({ useAuth: vi.fn(), hasAuthParams: () => false }));

// Widths and overlaps are not computed by jsdom; they are checked in a real browser.
function renderLayout(roles: string[]) {
  vi.mocked(useAuth).mockReturnValue(fakeAuth({ roles }));
  renderWithProviders(
    <Routes>
      <Route element={<AppLayout />}>
        <Route path="*" element={<p>content</p>} />
      </Route>
    </Routes>,
  );
}

describe('AppLayout user name', () => {
  it('is in the header, whole as a tooltip, and in the menu of narrow screens', () => {
    renderLayout(['SELLER']);

    const header = within(screen.getByRole('banner'));
    expect(header.getByText('Jane Doe')).toHaveAttribute('title', 'Jane Doe');
    const menu = screen.getByRole('navigation', { name: 'Main navigation' });
    expect(within(menu).getByText('Jane Doe')).toBeInTheDocument();
  });

  it('leaves the menu empty for a user without areas', () => {
    renderLayout([]);

    expect(screen.getByRole('navigation', { name: 'Main navigation' })).toBeEmptyDOMElement();
  });
});
