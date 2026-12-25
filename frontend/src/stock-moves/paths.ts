export const MOVES_PATH = '/warehouse/stock-moves';
export const NEW_MOVE_PATH = `${MOVES_PATH}/new`;

/** The move form of one product at one source location. */
export const moveFromPath = (productId: string, fromLocationId: string) =>
  `${NEW_MOVE_PATH}/${productId}/${fromLocationId}`;
