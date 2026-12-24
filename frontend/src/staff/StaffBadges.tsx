import { Badge } from '@mantine/core';
import { STATUS_LABELS, SYNC_LABELS } from './labels';
import type { StaffStatus, SyncStatus } from './types';

const STATUS_COLORS: Record<StaffStatus, string> = {
  PROVISIONING: 'yellow',
  ACTIVE: 'green',
  INACTIVE: 'gray',
};

const SYNC_COLORS: Record<SyncStatus, string> = {
  CREATE_PENDING: 'yellow',
  PENDING: 'blue',
  SYNCED: 'green',
  FAILED: 'red',
};

export function StaffStatusBadge({ status }: { status: StaffStatus }) {
  return <Badge color={STATUS_COLORS[status]}>{STATUS_LABELS[status]}</Badge>;
}

export function SyncStatusBadge({ status }: { status: SyncStatus }) {
  return (
    <Badge variant="light" color={SYNC_COLORS[status]}>
      {SYNC_LABELS[status]}
    </Badge>
  );
}
