import { Route, Routes } from 'react-router-dom';
import { ApplicationDetailPage } from '../applications/ApplicationDetailPage';
import { ApplicationListPage } from '../applications/ApplicationListPage';
import { WarehouseDetailPage } from '../warehouses/WarehouseDetailPage';
import { WarehouseCreatePage, WarehouseEditPage } from '../warehouses/WarehouseFormPages';
import { WarehouseListPage } from '../warehouses/WarehouseListPage';
import { AreaPage } from './AreaPage';
import { NotFound } from './NotFound';

export default function AdminArea() {
  return (
    <Routes>
      <Route index element={<AreaPage title="Admin area" areaId="admin" />} />
      <Route path="seller-applications" element={<ApplicationListPage />} />
      <Route path="seller-applications/:applicationId" element={<ApplicationDetailPage />} />
      <Route path="warehouses" element={<WarehouseListPage />} />
      <Route path="warehouses/new" element={<WarehouseCreatePage />} />
      <Route path="warehouses/:warehouseId" element={<WarehouseDetailPage />} />
      <Route path="warehouses/:warehouseId/edit" element={<WarehouseEditPage />} />
      <Route path="*" element={<NotFound />} />
    </Routes>
  );
}
