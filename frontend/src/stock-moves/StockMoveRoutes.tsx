import { Route, Routes } from 'react-router-dom';
import { NotFound } from '../pages/NotFound';
import { ChooseSourcePage } from './ChooseSourcePage';
import { MoveDetailPage } from './MoveDetailPage';
import { MoveFromPage } from './MoveFromPage';
import { MoveListPage } from './MoveListPage';

/** The screens under `/warehouse/stock-moves`, for every warehouse role (UC-INVENTORY-021). */
export default function StockMoveRoutes() {
  return (
    <Routes>
      <Route index element={<MoveListPage />} />
      <Route path="new" element={<ChooseSourcePage />} />
      <Route path="new/:productId/:locationId" element={<MoveFromPage />} />
      <Route path=":moveId" element={<MoveDetailPage />} />
      <Route path="*" element={<NotFound />} />
    </Routes>
  );
}
