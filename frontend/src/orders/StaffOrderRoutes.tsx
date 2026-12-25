import { Route, Routes } from 'react-router-dom';
import { RequireRole } from '../auth/RequireRole';
import { NotFound } from '../pages/NotFound';
import { PickOrderPage } from './PickOrderPage';
import { PICKERS } from './staffAccess';
import { StaffOrderDetailPage } from './StaffOrderDetailPage';
import { StaffOrderListPage } from './StaffOrderListPage';

/** The staff screens under `/warehouse/orders`. */
export default function StaffOrderRoutes() {
  return (
    <Routes>
      <Route index element={<StaffOrderListPage />} />
      <Route path=":orderId" element={<StaffOrderDetailPage />} />
      <Route element={<RequireRole roles={PICKERS} />}>
        <Route path=":orderId/pick" element={<PickOrderPage />} />
      </Route>
      <Route path="*" element={<NotFound />} />
    </Routes>
  );
}
