import { createTheme } from '@mantine/core';

// Single theme definition (ADR-0016): no per-screen colors or inline style overrides.
export const theme = createTheme({
  primaryColor: 'blue',
  defaultRadius: 'md',
  fontFamily: 'system-ui, -apple-system, "Segoe UI", Roboto, sans-serif',
});
