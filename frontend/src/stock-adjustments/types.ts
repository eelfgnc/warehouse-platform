import type { components, operations } from '../api/generated/inventory-service';
import type { StaffStockItem } from '../stock/staffTypes';

/** Stock adjustments are a staff view (UC-INVENTORY-010); sellers never see these. */
export type Adjustment = components['schemas']['StockAdjustmentResponse'];
export type AdjustmentDetail = components['schemas']['StockAdjustmentDetailResponse'];
export type AdjustmentInput = components['schemas']['CreateStockAdjustmentRequest'];
export type Reason = AdjustmentInput['reasonCode'];
export type DamageReason = NonNullable<AdjustmentInput['damageReasonCode']>;
export type AdjustmentQuery = NonNullable<
  operations['listStockAdjustments']['parameters']['query']
>;

/**
 * The stock of one product at one location, as last read. There may be no stock item yet: units can
 * be found where none were recorded (UC-INVENTORY-008 A1), then everything is zero.
 */
export type Source = Pick<
  StaffStockItem,
  | 'productId'
  | 'locationId'
  | 'warehouseId'
  | 'sellerId'
  | 'trackingMode'
  | 'onHand'
  | 'reserved'
  | 'available'
  | 'sku'
  | 'locationCode'
>;
