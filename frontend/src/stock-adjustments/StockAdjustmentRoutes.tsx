import { Route, Routes } from 'react-router-dom';
import { RequireRole } from '../auth/RequireRole';
import { NotFound } from '../pages/NotFound';
import { ADJUSTERS } from './access';
import { AdjustFromPage } from './AdjustFromPage';
import { AdjustmentDetailPage } from './AdjustmentDetailPage';
import { AdjustmentListPage } from './AdjustmentListPage';
import { ChooseAdjustPage } from './ChooseAdjustPage';

/**
 * The screens under `/warehouse/manager/stock-adjustments`: managers and admins read
 * (UC-INVENTORY-010), only managers adjust (UC-INVENTORY-008 and 009).
 */
export default function StockAdjustmentRoutes() {
  return (
    <Routes>
      <Route index element={<AdjustmentListPage />} />
      <Route element={<RequireRole roles={ADJUSTERS} />}>
        <Route path="new" element={<ChooseAdjustPage />} />
        <Route path="new/:productId/:locationId" element={<AdjustFromPage />} />
      </Route>
      <Route path=":adjustmentId" element={<AdjustmentDetailPage />} />
      <Route path="*" element={<NotFound />} />
    </Routes>
  );
}
