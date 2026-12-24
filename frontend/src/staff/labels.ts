import type { StaffRole, StaffStatus, SyncStatus } from './types';

export const ROLE_LABELS: Record<StaffRole, string> = {
  WAREHOUSE_WORKER: 'Warehouse worker',
  WAREHOUSE_MANAGER: 'Warehouse manager',
};

export const STATUS_LABELS: Record<StaffStatus, string> = {
  PROVISIONING: 'Provisioning',
  ACTIVE: 'Active',
  INACTIVE: 'Inactive',
};

export const SYNC_LABELS: Record<SyncStatus, string> = {
  CREATE_PENDING: 'Account not created yet',
  PENDING: 'Update pending',
  SYNCED: 'In sync',
  FAILED: 'Sync failed',
};

export const ROLES = Object.keys(ROLE_LABELS) as StaffRole[];
export const STATUSES = Object.keys(STATUS_LABELS) as StaffStatus[];
export const ROLE_OPTIONS = ROLES.map((value) => ({ value, label: ROLE_LABELS[value] }));
export const STATUS_OPTIONS = STATUSES.map((value) => ({ value, label: STATUS_LABELS[value] }));
