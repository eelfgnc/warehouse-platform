import { Badge } from '@mantine/core';
import { STATUS_LABELS } from './labels';
import type { ShipmentStatus } from './types';

const COLORS: Record<ShipmentStatus, string> = {
  DRAFT: 'gray',
  SUBMITTED: 'blue',
  RECEIVED: 'cyan',
  INSPECTED: 'violet',
  COMPLETED: 'green',
  CANCELLED: 'red',
};

export function ShipmentStatusBadge({ status }: { status: ShipmentStatus }) {
  return <Badge color={COLORS[status]}>{STATUS_LABELS[status] ?? status}</Badge>;
}
