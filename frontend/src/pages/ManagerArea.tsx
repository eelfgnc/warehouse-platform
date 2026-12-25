import { Route, Routes } from 'react-router-dom';
import { MANAGER_STAFF_PATH } from '../staff/paths';
import { StaffDetailPage } from '../staff/StaffDetailPage';
import { StaffListPage } from '../staff/StaffListPage';
import StockAdjustmentRoutes from '../stock-adjustments/StockAdjustmentRoutes';
import { AreaPage } from './AreaPage';
import { NotFound } from './NotFound';

export default function ManagerArea() {
  return (
    <Routes>
      <Route index element={<AreaPage title="Warehouse manager area" areaId="manager" />} />
      <Route path="staff" element={<StaffListPage basePath={MANAGER_STAFF_PATH} />} />
      <Route
        path="staff/:staffMemberId"
        element={<StaffDetailPage basePath={MANAGER_STAFF_PATH} />}
      />
      <Route path="stock-adjustments/*" element={<StockAdjustmentRoutes />} />
      <Route path="*" element={<NotFound />} />
    </Routes>
  );
}
