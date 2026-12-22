import { Route, Routes } from 'react-router-dom';
import { useCurrentUser } from '../auth/useCurrentUser';
import { ProductDetailPage } from '../products/ProductDetailPage';
import { ProductListPage } from '../products/ProductListPage';
import { AreaPage } from './AreaPage';
import { NotFound } from './NotFound';

const PRODUCTS = '/warehouse/products';

export default function WarehouseArea() {
  const isAdmin = useCurrentUser()?.roles.includes('ADMIN') ?? false;
  return (
    <Routes>
      <Route index element={<AreaPage title="Warehouse worker area" areaId="warehouse" />} />
      <Route path="products" element={<ProductListPage basePath={PRODUCTS} staff />} />
      <Route
        path="products/:productId"
        element={<ProductDetailPage basePath={PRODUCTS} canChangeStatus={isAdmin} showSeller />}
      />
      <Route path="*" element={<NotFound />} />
    </Routes>
  );
}
