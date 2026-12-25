import type { components, operations } from '../api/generated/inventory-service';

export type StockSummary = components['schemas']['StockSummaryResponse'];
export type Unit = components['schemas']['UnitResponse'];
export type UnitDetail = components['schemas']['UnitDetailResponse'];
export type UnitHistoryEntry = components['schemas']['UnitHistoryEntry'];
export type UnitStatus = Unit['status'];
export type HistoryCause = UnitHistoryEntry['cause'];
export type Threshold = components['schemas']['LowStockThresholdResponse'];
/** The threshold of a product as its stock summary tells it. */
export interface StoredThreshold {
  threshold: number;
  version: number;
  lowStock: boolean;
}
export type Adjustment = components['schemas']['SellerAdjustmentResponse'];
export type StockListQuery = NonNullable<operations['listStockSummaries']['parameters']['query']>;
export type UnitListQuery = NonNullable<operations['listInventoryUnits']['parameters']['query']>;
