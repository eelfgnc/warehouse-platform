import type { components, operations } from '../api/generated/inventory-service';

/** Stock moves are a staff view (UC-INVENTORY-021); sellers never see them. */
export type StockMove = components['schemas']['StockMoveResponse'];
export type StockMoveDetail = components['schemas']['StockMoveDetailResponse'];
export type MoveInput = components['schemas']['CreateStockMoveRequest'];
export type StockMoveQuery = NonNullable<operations['listStockMoves']['parameters']['query']>;
