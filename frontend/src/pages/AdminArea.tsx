import { Route, Routes } from 'react-router-dom';
import { ApplicationDetailPage } from '../applications/ApplicationDetailPage';
import { ApplicationListPage } from '../applications/ApplicationListPage';
import { StaffAbsencesPage } from '../staff/StaffAbsencesPage';
import { StaffCreatePage } from '../staff/StaffCreatePage';
import { StaffDetailPage } from '../staff/StaffDetailPage';
import { StaffEditPage, StaffWarehousesPage } from '../staff/StaffEditPages';
import { StaffListPage } from '../staff/StaffListPage';
import { ADMIN_STAFF_PATH } from '../staff/paths';
import { WarehouseDetailPage } from '../warehouses/WarehouseDetailPage';
import { WarehouseCreatePage, WarehouseEditPage } from '../warehouses/WarehouseFormPages';
import { WarehouseListPage } from '../warehouses/WarehouseListPage';
import { ADMIN_SELLERS_PATH } from '../sellers/paths';
import { SellerDetailPage } from '../sellers/SellerDetailPage';
import { SellerEditPage } from '../sellers/SellerEditPage';
import { SellerListPage } from '../sellers/SellerListPage';
import { AreaPage } from './AreaPage';
import { NotFound } from './NotFound';

export default function AdminArea() {
  return (
    <Routes>
      <Route index element={<AreaPage title="Admin area" areaId="admin" />} />
      <Route path="seller-applications" element={<ApplicationListPage />} />
      <Route path="seller-applications/:applicationId" element={<ApplicationDetailPage />} />
      <Route path="sellers" element={<SellerListPage basePath={ADMIN_SELLERS_PATH} />} />
      <Route
        path="sellers/:sellerId"
        element={<SellerDetailPage basePath={ADMIN_SELLERS_PATH} canManage />}
      />
      <Route
        path="sellers/:sellerId/edit"
        element={<SellerEditPage basePath={ADMIN_SELLERS_PATH} />}
      />
      <Route path="warehouses" element={<WarehouseListPage />} />
      <Route path="warehouses/new" element={<WarehouseCreatePage />} />
      <Route path="warehouses/:warehouseId" element={<WarehouseDetailPage />} />
      <Route path="warehouses/:warehouseId/edit" element={<WarehouseEditPage />} />
      <Route path="staff" element={<StaffListPage basePath={ADMIN_STAFF_PATH} canCreate />} />
      <Route path="staff/new" element={<StaffCreatePage />} />
      <Route
        path="staff/:staffMemberId"
        element={<StaffDetailPage basePath={ADMIN_STAFF_PATH} canManage />}
      />
      <Route path="staff/:staffMemberId/edit" element={<StaffEditPage />} />
      <Route path="staff/:staffMemberId/warehouses" element={<StaffWarehousesPage />} />
      <Route
        path="staff/:staffMemberId/absences"
        element={<StaffAbsencesPage basePath={ADMIN_STAFF_PATH} />}
      />
      <Route path="*" element={<NotFound />} />
    </Routes>
  );
}
