import { Route, Routes } from 'react-router-dom';
import { NotFound } from '../pages/NotFound';
import { StaffStockListPage } from './StaffStockListPage';
import { StaffUnitDetailPage } from './StaffUnitDetailPage';
import { StaffUnitListPage } from './StaffUnitListPage';

/** The staff screens under `/warehouse/stock`. */
export default function StaffStockRoutes() {
  return (
    <Routes>
      <Route index element={<StaffStockListPage />} />
      <Route path="units" element={<StaffUnitListPage />} />
      <Route path="units/:unitId" element={<StaffUnitDetailPage />} />
      <Route path="*" element={<NotFound />} />
    </Routes>
  );
}
