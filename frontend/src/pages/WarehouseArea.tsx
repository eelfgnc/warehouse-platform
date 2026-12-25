import { Route, Routes } from 'react-router-dom';
import { RequireRole } from '../auth/RequireRole';
import { useCurrentUser } from '../auth/useCurrentUser';
import { RECEIVERS } from '../inbound/access';
import { InspectShipmentPage } from '../inbound/InspectShipmentPage';
import { PutAwayShipmentPage } from '../inbound/PutAwayShipmentPage';
import { ReceiveShipmentPage } from '../inbound/ReceiveShipmentPage';
import { StaffShipmentDetailPage } from '../inbound/StaffShipmentDetailPage';
import { StaffShipmentListPage } from '../inbound/StaffShipmentListPage';
import { UnitBarcodesPage } from '../inbound/UnitBarcodesPage';
import { LocationDetailPage } from '../locations/LocationDetailPage';
import { LocationCreatePage, LocationEditPage } from '../locations/LocationFormPages';
import { LocationListPage } from '../locations/LocationListPage';
import { LOCATION_MANAGERS } from '../locations/paths';
import StaffOrderRoutes from '../orders/StaffOrderRoutes';
import { MyAbsencesPage } from '../staff/MyAbsencesPage';
import { ProductDetailPage } from '../products/ProductDetailPage';
import { ProductListPage } from '../products/ProductListPage';
import { STAFF_SELLERS_PATH } from '../sellers/paths';
import { SellerDetailPage } from '../sellers/SellerDetailPage';
import { SellerListPage } from '../sellers/SellerListPage';
import StaffStockRoutes from '../stock/StaffStockRoutes';
import TaskRoutes from '../tasks/TaskRoutes';
import { AreaPage } from './AreaPage';
import { NotFound } from './NotFound';

const PRODUCTS = '/warehouse/products';

export default function WarehouseArea() {
  const isAdmin = useCurrentUser()?.roles.includes('ADMIN') ?? false;
  return (
    <Routes>
      <Route index element={<AreaPage title="Warehouse worker area" areaId="warehouse" />} />
      <Route path="tasks/*" element={<TaskRoutes />} />
      <Route path="inbound-shipments" element={<StaffShipmentListPage />} />
      <Route path="inbound-shipments/:shipmentId" element={<StaffShipmentDetailPage />} />
      <Route element={<RequireRole roles={RECEIVERS} />}>
        <Route path="inbound-shipments/:shipmentId/receive" element={<ReceiveShipmentPage />} />
        <Route path="inbound-shipments/:shipmentId/inspect" element={<InspectShipmentPage />} />
        <Route path="inbound-shipments/:shipmentId/put-away" element={<PutAwayShipmentPage />} />
      </Route>
      <Route path="inbound-shipments/:shipmentId/barcodes" element={<UnitBarcodesPage />} />
      <Route path="absences" element={<MyAbsencesPage />} />
      <Route path="orders/*" element={<StaffOrderRoutes />} />
      <Route path="stock/*" element={<StaffStockRoutes />} />
      <Route path="sellers" element={<SellerListPage basePath={STAFF_SELLERS_PATH} />} />
      <Route
        path="sellers/:sellerId"
        element={<SellerDetailPage basePath={STAFF_SELLERS_PATH} />}
      />
      <Route path="products" element={<ProductListPage basePath={PRODUCTS} staff />} />
      <Route
        path="products/:productId"
        element={<ProductDetailPage basePath={PRODUCTS} canChangeStatus={isAdmin} showSeller />}
      />
      <Route path="locations" element={<LocationListPage />} />
      <Route path="locations/:locationId" element={<LocationDetailPage />} />
      <Route element={<RequireRole roles={LOCATION_MANAGERS} />}>
        <Route path="locations/new" element={<LocationCreatePage />} />
        <Route path="locations/:locationId/edit" element={<LocationEditPage />} />
      </Route>
      <Route path="*" element={<NotFound />} />
    </Routes>
  );
}
