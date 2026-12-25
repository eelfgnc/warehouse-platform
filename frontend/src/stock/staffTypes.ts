import type { components, operations } from '../api/generated/inventory-service';

/** The warehouse views of stock (UC-INVENTORY-003). The seller screens never use them. */
export type StaffStockItem = components['schemas']['StockItemResponse'];
export type StaffUnit = components['schemas']['StaffUnitResponse'];
export type StaffUnitDetail = components['schemas']['StaffUnitDetailResponse'];
export type StaffHistoryEntry = components['schemas']['StaffUnitHistoryEntry'];
export type StaffHistoryCause = StaffHistoryEntry['cause'];
export type StaffStockItemQuery = NonNullable<operations['listStockItems']['parameters']['query']>;
export type StaffUnitListQuery = NonNullable<
  operations['listStaffInventoryUnits']['parameters']['query']
>;
