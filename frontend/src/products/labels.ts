import type { TrackingMode } from './types';

export const TRACKING_MODE_LABELS: Record<TrackingMode, string> = {
  QUANTITY: 'Quantity',
  SERIALIZED: 'Serialized',
};

export const TRACKING_MODE_OPTIONS = (Object.keys(TRACKING_MODE_LABELS) as TrackingMode[]).map(
  (value) => ({ value, label: TRACKING_MODE_LABELS[value] }),
);

export const formatDateTime = (iso: string): string =>
  new Date(iso).toLocaleString('en-US', { dateStyle: 'medium', timeStyle: 'short' });
