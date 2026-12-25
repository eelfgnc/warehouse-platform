import { OrderStepPage } from './OrderStepPage';
import { ShipForm } from './ShipForm';

/** UC-FULFILLMENT-012 */
export function ShipOrderPage() {
  return <OrderStepPage title="Ship">{(order) => <ShipForm order={order} />}</OrderStepPage>;
}
