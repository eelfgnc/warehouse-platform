import { Route, Routes } from 'react-router-dom';
import { NotFound } from '../pages/NotFound';
import { LotDetailPage } from './LotDetailPage';
import { LotListPage } from './LotListPage';

/** The seller's quarantine screens, below `/seller/quarantine`. */
export default function SellerQuarantineRoutes() {
  return (
    <Routes>
      <Route index element={<LotListPage />} />
      <Route path=":lotId" element={<LotDetailPage />} />
      <Route path="*" element={<NotFound />} />
    </Routes>
  );
}
