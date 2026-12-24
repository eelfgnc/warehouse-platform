import type { components, operations } from '../api/generated/fulfillment-service';

/** The seller view. The staff schemas of the service are not used by the seller screens. */
export type Order = components['schemas']['FulfillmentOrderResponse'];
export type OrderSummary = components['schemas']['FulfillmentOrderSummaryResponse'];
export type OrderStatus = Order['status'];
export type OrderType = Order['type'];
export type OrderLine = components['schemas']['OrderLine'];
export type HoldShortage = components['schemas']['HoldShortage'];
export type CreateOrderInput = components['schemas']['CreateOrderRequest'];
export type CancelOrderInput = components['schemas']['CancelFulfillmentOrderRequest'];
export type OrderListQuery = NonNullable<
  operations['listFulfillmentOrders']['parameters']['query']
>;
