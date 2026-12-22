import { Route, Routes } from 'react-router-dom';
import { ProductDetailPage } from '../products/ProductDetailPage';
import { ProductCreatePage, ProductEditPage } from '../products/ProductFormPages';
import { ProductListPage } from '../products/ProductListPage';
import { AreaPage } from './AreaPage';
import { NotFound } from './NotFound';

const PRODUCTS = '/seller/products';

export default function SellerArea() {
  return (
    <Routes>
      <Route index element={<AreaPage title="Seller area" areaId="seller" />} />
      <Route path="products" element={<ProductListPage basePath={PRODUCTS} />} />
      <Route path="products/new" element={<ProductCreatePage basePath={PRODUCTS} />} />
      <Route
        path="products/:productId"
        element={<ProductDetailPage basePath={PRODUCTS} canEdit canChangeStatus />}
      />
      <Route path="products/:productId/edit" element={<ProductEditPage basePath={PRODUCTS} />} />
      <Route path="*" element={<NotFound />} />
    </Routes>
  );
}
