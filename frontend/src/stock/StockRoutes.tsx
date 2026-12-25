import { Route, Routes } from 'react-router-dom';
import { NotFound } from '../pages/NotFound';
import { CorrectionHistoryPage } from './CorrectionHistoryPage';
import { StockListPage } from './StockListPage';
import { UnitDetailPage } from './UnitDetailPage';
import { UnitListPage } from './UnitListPage';

/** The seller's stock screens, below `basePath`. */
export function StockRoutes({ basePath }: { basePath: string }) {
  return (
    <Routes>
      <Route index element={<StockListPage basePath={basePath} />} />
      <Route path="units" element={<UnitListPage basePath={basePath} />} />
      <Route path="units/:unitId" element={<UnitDetailPage basePath={basePath} />} />
      <Route
        path=":productId/corrections"
        element={<CorrectionHistoryPage basePath={basePath} />}
      />
      <Route path="*" element={<NotFound />} />
    </Routes>
  );
}
