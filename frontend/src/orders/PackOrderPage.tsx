import { OrderStepPage } from './OrderStepPage';
import { PackForm } from './PackForm';

/** UC-FULFILLMENT-011 */
export function PackOrderPage() {
  return <OrderStepPage title="Pack">{(order) => <PackForm order={order} />}</OrderStepPage>;
}
