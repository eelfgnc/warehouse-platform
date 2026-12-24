import type { components } from '../api/generated/warehouse-service';

export type Location = components['schemas']['LocationResponse'];
export type LocationType = Location['type'];
/** `warehouseId` is only used when a location is created; it never changes afterwards. */
export type LocationInput = components['schemas']['CreateLocationRequest'];
export type LocationAction = 'deactivate' | 'reactivate';
