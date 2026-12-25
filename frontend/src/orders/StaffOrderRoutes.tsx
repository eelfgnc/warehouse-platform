import { Route, Routes } from 'react-router-dom';
import { RequireRole } from '../auth/RequireRole';
import { NotFound } from '../pages/NotFound';
import { PackOrderPage } from './PackOrderPage';
import { PickOrderPage } from './PickOrderPage';
import { ShipOrderPage } from './ShipOrderPage';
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
        <Route path=":orderId/pack" element={<PackOrderPage />} />
        <Route path=":orderId/ship" element={<ShipOrderPage />} />
      </Route>
      <Route path="*" element={<NotFound />} />
    </Routes>
  );
}
