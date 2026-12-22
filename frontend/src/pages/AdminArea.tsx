import { Route, Routes } from 'react-router-dom';
import { ApplicationDetailPage } from '../applications/ApplicationDetailPage';
import { ApplicationListPage } from '../applications/ApplicationListPage';
import { AreaPage } from './AreaPage';
import { NotFound } from './NotFound';

export default function AdminArea() {
  return (
    <Routes>
      <Route index element={<AreaPage title="Admin area" areaId="admin" />} />
      <Route path="seller-applications" element={<ApplicationListPage />} />
      <Route path="seller-applications/:applicationId" element={<ApplicationDetailPage />} />
      <Route path="*" element={<NotFound />} />
    </Routes>
  );
}
