import { MantineProvider } from '@mantine/core';
import { Notifications } from '@mantine/notifications';
import { QueryClientProvider } from '@tanstack/react-query';
import { AuthProvider } from 'react-oidc-context';
import { createBrowserRouter, RouterProvider } from 'react-router-dom';
import { createQueryClient } from './api/queryClient';
import { buildOidcConfig } from './auth/oidc';
import { readConfig } from './config/env';
import { AppRoutes } from './routes';
import { theme } from './theme';

const queryClient = createQueryClient();
const router = createBrowserRouter([{ path: '*', element: <AppRoutes /> }]);
const oidcConfig = buildOidcConfig(
  readConfig(),
  (path) => void router.navigate(path, { replace: true }),
);

export function App() {
  return (
    <MantineProvider theme={theme} defaultColorScheme="auto">
      <Notifications />
      <AuthProvider {...oidcConfig}>
        <QueryClientProvider client={queryClient}>
          <RouterProvider router={router} />
        </QueryClientProvider>
      </AuthProvider>
    </MantineProvider>
  );
}
