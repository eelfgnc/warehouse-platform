import { Route, Routes } from 'react-router-dom';
import { NotFound } from '../pages/NotFound';
import { LotDetailPage } from './LotDetailPage';
import { LotListPage } from './LotListPage';

/** The staff screens under `/warehouse/quarantine`. */
export default function QuarantineRoutes() {
  return (
    <Routes>
      <Route index element={<LotListPage />} />
      <Route path=":lotId" element={<LotDetailPage />} />
      <Route path="*" element={<NotFound />} />
    </Routes>
  );
}
