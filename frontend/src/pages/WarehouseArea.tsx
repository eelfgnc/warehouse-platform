import { Route, Routes } from 'react-router-dom';
import { RequireRole } from '../auth/RequireRole';
import { useCurrentUser } from '../auth/useCurrentUser';
import { LocationDetailPage } from '../locations/LocationDetailPage';
import { LocationCreatePage, LocationEditPage } from '../locations/LocationFormPages';
import { LocationListPage } from '../locations/LocationListPage';
import { LOCATION_MANAGERS } from '../locations/paths';
import { ProductDetailPage } from '../products/ProductDetailPage';
import { ProductListPage } from '../products/ProductListPage';
import { STAFF_SELLERS_PATH } from '../sellers/paths';
import { SellerDetailPage } from '../sellers/SellerDetailPage';
import { SellerListPage } from '../sellers/SellerListPage';
import { AreaPage } from './AreaPage';
import { NotFound } from './NotFound';

const PRODUCTS = '/warehouse/products';

export default function WarehouseArea() {
  const isAdmin = useCurrentUser()?.roles.includes('ADMIN') ?? false;
  return (
    <Routes>
      <Route index element={<AreaPage title="Warehouse worker area" areaId="warehouse" />} />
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
