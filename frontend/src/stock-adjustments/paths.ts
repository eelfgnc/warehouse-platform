export const ADJUSTMENTS_PATH = '/warehouse/manager/stock-adjustments';
export const NEW_ADJUSTMENT_PATH = `${ADJUSTMENTS_PATH}/new`;

/** The adjustment form of one product at one location. */
export const adjustPath = (productId: string, locationId: string) =>
  `${NEW_ADJUSTMENT_PATH}/${productId}/${locationId}`;
