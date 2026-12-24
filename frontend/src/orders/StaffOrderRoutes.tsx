import { Route, Routes } from 'react-router-dom';
import { NotFound } from '../pages/NotFound';
import { StaffOrderDetailPage } from './StaffOrderDetailPage';
import { StaffOrderListPage } from './StaffOrderListPage';

/** The staff screens under `/warehouse/orders`. */
export default function StaffOrderRoutes() {
  return (
    <Routes>
      <Route index element={<StaffOrderListPage />} />
      <Route path=":orderId" element={<StaffOrderDetailPage />} />
      <Route path="*" element={<NotFound />} />
    </Routes>
  );
}
