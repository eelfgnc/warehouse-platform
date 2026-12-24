import { Badge } from '@mantine/core';
import { PROVISIONING_LABELS } from './labels';
import type { ProvisioningStatus } from './types';

const COLORS: Record<ProvisioningStatus, string> = {
  PENDING: 'blue',
  SYNCED: 'green',
  FAILED: 'red',
};

export function ProvisioningBadge({ status }: { status: ProvisioningStatus }) {
  return <Badge color={COLORS[status]}>{PROVISIONING_LABELS[status] ?? status}</Badge>;
}
