import { ActionIcon, Button, Checkbox } from '@mantine/core';
import { screen } from '@testing-library/react';
import { Route, Routes } from 'react-router-dom';
import { WarehouseTheme } from './pages/WarehouseTheme';
import { renderWithProviders } from './test/render';

function Controls() {
  return (
    <>
      <Button>Confirm</Button>
      <ActionIcon aria-label="More">x</ActionIcon>
      <Checkbox label="Done" />
    </>
  );
}

describe('warehouse theme', () => {
  it('applies large touch-target sizes under WarehouseTheme', () => {
    renderWithProviders(
      <Routes>
        <Route element={<WarehouseTheme />}>
          <Route path="*" element={<Controls />} />
        </Route>
      </Routes>,
    );
    expect(screen.getByRole('button', { name: 'Confirm' })).toHaveAttribute('data-size', 'lg');
    expect(screen.getByRole('button', { name: 'More' })).toHaveAttribute('data-size', 'xl');
    expect(screen.getByRole('checkbox').closest('[data-size]')).toHaveAttribute('data-size', 'lg');
  });

  it('keeps default sizes outside warehouse areas', () => {
    renderWithProviders(<Controls />);
    expect(screen.getByRole('button', { name: 'Confirm' })).not.toHaveAttribute('data-size', 'lg');
  });
});
