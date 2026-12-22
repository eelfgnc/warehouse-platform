import { Badge } from '@mantine/core';
import type { ApplicationStatus } from './types';

const STATUS_LABELS: Record<ApplicationStatus, string> = {
  PENDING: 'Pending',
  APPROVED: 'Approved',
  REJECTED: 'Rejected',
};
const COLORS: Record<ApplicationStatus, string> = {
  PENDING: 'yellow',
  APPROVED: 'green',
  REJECTED: 'red',
};

export function StatusBadge({ status }: { status: ApplicationStatus }) {
  return <Badge color={COLORS[status]}>{STATUS_LABELS[status] ?? status}</Badge>;
}
