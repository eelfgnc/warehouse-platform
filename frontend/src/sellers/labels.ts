import type { ProvisioningStatus } from './types';

export const PROVISIONING_LABELS: Record<ProvisioningStatus, string> = {
  PENDING: 'Pending',
  SYNCED: 'Synced',
  FAILED: 'Failed',
};

export const PROVISIONING_STATUSES = Object.keys(PROVISIONING_LABELS) as ProvisioningStatus[];
