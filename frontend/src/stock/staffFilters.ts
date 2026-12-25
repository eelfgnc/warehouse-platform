export interface StaffIdFilters {
  warehouseId?: string;
  locationId?: string;
  productId?: string;
  sellerId?: string;
}

const UUID = /^[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}$/i;

export const isUuid = (value: string): boolean => UUID.test(value);

/** A hand-edited ID in the address would only be answered with an error: it is left out. */
export function validIds(filters: StaffIdFilters): StaffIdFilters {
  const id = (value: string | undefined) => (value && isUuid(value) ? value : undefined);
  return {
    warehouseId: id(filters.warehouseId),
    locationId: id(filters.locationId),
    productId: id(filters.productId),
    sellerId: id(filters.sellerId),
  };
}
