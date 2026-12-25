import type { components, operations } from '../api/generated/fulfillment-service';

/** The staff view of fulfillment orders (UC-FULFILLMENT-009). The seller screens never use it. */
export type StaffOrder = components['schemas']['StaffFulfillmentOrderResponse'];
export type StaffOrderSummary = components['schemas']['StaffFulfillmentOrderSummaryResponse'];
export type PickAllocation = components['schemas']['PickAllocation'];
export type PickInput = components['schemas']['ConfirmPickRequest'];
export type PackInput = components['schemas']['PackOrderRequest'];
export type ShipInput = components['schemas']['ShipOrderRequest'];
export type Parcel = components['schemas']['Parcel'];
export type StaffCancelOrderInput = components['schemas']['StaffCancelFulfillmentOrderRequest'];
export type StaffCancelReasonCode = StaffCancelOrderInput['reasonCode'];
export type CorrectTrackingInput = components['schemas']['CorrectTrackingRequest'];
export type StaffOrderListQuery = NonNullable<
  operations['listFulfillmentOrdersAsStaff']['parameters']['query']
>;
