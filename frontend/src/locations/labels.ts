import type { LocationType } from './types';

export const TYPE_LABELS: Record<LocationType, string> = {
  RECEIVING: 'Receiving',
  STORAGE: 'Storage',
  QUARANTINE: 'Quarantine',
  PACKING: 'Packing',
  SHIPPING: 'Shipping',
};

export const LOCATION_TYPES = Object.keys(TYPE_LABELS) as LocationType[];

export const TYPE_OPTIONS = LOCATION_TYPES.map((value) => ({ value, label: TYPE_LABELS[value] }));
