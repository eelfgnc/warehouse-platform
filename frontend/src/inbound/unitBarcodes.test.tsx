import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { screen, within } from '@testing-library/react';
import { useAuth } from 'react-oidc-context';
import { Route, Routes } from 'react-router-dom';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { fakeAuth } from '../test/auth';
import { renderWithProviders } from '../test/render';
import { ID, RECEIVED } from '../test/staffShipment';
import { UnitBarcodesPage } from './UnitBarcodesPage';

vi.mock('react-oidc-context', () => ({ useAuth: vi.fn() }));

describe('printable unit barcodes', () => {
  afterEach(() => vi.unstubAllGlobals());

  it('shows a scannable symbol for every unit, in the order of labelling', async () => {
    vi.mocked(useAuth).mockReturnValue(fakeAuth({ roles: ['WAREHOUSE_WORKER'] }));
    const units = [
      { unitId: 'u-2', index: 1, barcode: 'IU0000000002', outcome: 'ACCEPTED' },
      { unitId: 'u-1', index: 0, barcode: 'IU0000000001', outcome: 'ACCEPTED' },
    ];
    const lines = RECEIVED.lines.map((line) => (line.id === 'l-2' ? { ...line, units } : line));
    vi.stubGlobal(
      'fetch',
      vi.fn(() => Promise.resolve(Response.json({ ...RECEIVED, lines }))),
    );

    renderWithProviders(
      <QueryClientProvider client={new QueryClient()}>
        <Routes>
          <Route path="/:shipmentId" element={<UnitBarcodesPage />} />
        </Routes>
      </QueryClientProvider>,
      [`/${ID}`],
    );

    const table = await screen.findByRole('table', { name: 'Line 2: CAM-1 - Camera' });
    expect(
      within(table)
        .getAllByRole('img')
        .map((symbol) => symbol.getAttribute('aria-label')),
    ).toEqual(['Barcode IU0000000001', 'Barcode IU0000000002']);
  });
});
