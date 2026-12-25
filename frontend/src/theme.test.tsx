import { ActionIcon, Button, Checkbox, MultiSelect } from '@mantine/core';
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
      <MultiSelect label="Status" data={[]} />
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
    const multiSelect = screen.getByRole('combobox', { name: 'Status' });
    expect(multiSelect.closest('[data-size]')).toHaveAttribute('data-size', 'lg');
    // the CSS rules for notifications, dialogs, clear and pill buttons hang on this marker
    expect(multiSelect.closest('[data-warehouse-area]')).not.toBeNull();
  });

  it('keeps default sizes outside warehouse areas', () => {
    renderWithProviders(<Controls />);
    expect(screen.getByRole('button', { name: 'Confirm' })).not.toHaveAttribute('data-size', 'lg');
    expect(document.querySelector('[data-warehouse-area]')).toBeNull();
  });
});
