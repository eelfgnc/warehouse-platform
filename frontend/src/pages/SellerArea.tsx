import { Route, Routes } from 'react-router-dom';
import { ShipmentDetailPage } from '../inbound/ShipmentDetailPage';
import { ShipmentCreatePage, ShipmentEditPage } from '../inbound/ShipmentFormPages';
import { ShipmentListPage } from '../inbound/ShipmentListPage';
import { ProductDetailPage } from '../products/ProductDetailPage';
import { ProductCreatePage, ProductEditPage } from '../products/ProductFormPages';
import { ProductListPage } from '../products/ProductListPage';
import { ProfilePage } from '../profile/ProfilePage';
import { AreaPage } from './AreaPage';
import { NotFound } from './NotFound';

const PRODUCTS = '/seller/products';
const SHIPMENTS = '/seller/inbound-shipments';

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
      <Route path="inbound-shipments" element={<ShipmentListPage basePath={SHIPMENTS} />} />
      <Route path="inbound-shipments/new" element={<ShipmentCreatePage basePath={SHIPMENTS} />} />
      <Route
        path="inbound-shipments/:shipmentId/edit"
        element={<ShipmentEditPage basePath={SHIPMENTS} />}
      />
      <Route
        path="inbound-shipments/:shipmentId"
        element={<ShipmentDetailPage basePath={SHIPMENTS} />}
      />
      <Route path="profile" element={<ProfilePage />} />
      <Route path="*" element={<NotFound />} />
    </Routes>
  );
}
