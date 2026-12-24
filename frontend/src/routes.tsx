import { lazy, Suspense } from 'react';
import { Route, Routes } from 'react-router-dom';
import { RequireAuth } from './auth/RequireAuth';
import { RequireRole } from './auth/RequireRole';
import { AppLayout } from './components/AppLayout';
import { LoadingState } from './components/LoadingState';
import { NotificationsPage } from './notifications/NotificationsPage';
import { NOTIFICATIONS_PATH, WAREHOUSE_NOTIFICATIONS_PATH } from './notifications/paths';
import { Home } from './pages/Home';
import { NotFound } from './pages/NotFound';
import { WarehouseTheme } from './pages/WarehouseTheme';

// Each area is lazily loaded (ADR-0010).
const ApplicantArea = lazy(() => import('./applicant/ApplicantArea'));
const SellerArea = lazy(() => import('./pages/SellerArea'));
const WarehouseArea = lazy(() => import('./pages/WarehouseArea'));
const ManagerArea = lazy(() => import('./pages/ManagerArea'));
const AdminArea = lazy(() => import('./pages/AdminArea'));

export function AppRoutes() {
  return (
    <Suspense fallback={<LoadingState />}>
      <Routes>
        <Route element={<RequireAuth />}>
          <Route element={<AppLayout />}>
            <Route index element={<Home />} />
            <Route path="/apply" element={<ApplicantArea />} />
            <Route path={NOTIFICATIONS_PATH} element={<NotificationsPage />} />
            <Route element={<RequireRole roles={['SELLER']} />}>
              <Route path="/seller/*" element={<SellerArea />} />
            </Route>
            <Route element={<WarehouseTheme />}>
              <Route element={<RequireRole roles={['WAREHOUSE_MANAGER', 'ADMIN']} />}>
                <Route path="/warehouse/manager/*" element={<ManagerArea />} />
              </Route>
              <Route
                element={<RequireRole roles={['WAREHOUSE_WORKER', 'WAREHOUSE_MANAGER', 'ADMIN']} />}
              >
                <Route path="/warehouse/*" element={<WarehouseArea />} />
                <Route path={WAREHOUSE_NOTIFICATIONS_PATH} element={<NotificationsPage />} />
              </Route>
            </Route>
            <Route element={<RequireRole roles={['ADMIN']} />}>
              <Route path="/admin/*" element={<AdminArea />} />
            </Route>
            <Route path="*" element={<NotFound />} />
          </Route>
        </Route>
      </Routes>
    </Suspense>
  );
}
