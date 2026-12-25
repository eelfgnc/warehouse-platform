import { MantineThemeProvider } from '@mantine/core';
import { Outlet } from 'react-router-dom';
import { warehouseTheme } from '../theme';

/** Applies the tablet-first touch-target theme to all /warehouse/... screens (ADR-0016). */
export function WarehouseTheme() {
  return (
    <MantineThemeProvider theme={warehouseTheme}>
      {/* the marker for the touch targets in theme.module.css */}
      <div data-warehouse-area>
        <Outlet />
      </div>
    </MantineThemeProvider>
  );
}
