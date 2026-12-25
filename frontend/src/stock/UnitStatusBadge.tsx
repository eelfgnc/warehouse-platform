import { Badge } from '@mantine/core';
import { STATUS_LABELS } from './labels';
import type { UnitStatus } from './types';

const COLORS: Record<UnitStatus, string> = {
  AVAILABLE: 'green',
  RESERVED: 'blue',
  PICKED: 'violet',
  PACKED: 'grape',
  SHIPPED: 'gray',
  QUARANTINED: 'orange',
  DISPOSED: 'dark',
  RETURNED_TO_SELLER: 'cyan',
  LOST: 'red',
};

export function UnitStatusBadge({
  status,
  labels = STATUS_LABELS,
}: {
  status: UnitStatus;
  /** Staff screens pass their own wording. */
  labels?: Record<UnitStatus, string>;
}) {
  return (
    <Badge color={COLORS[status]} miw="max-content">
      {labels[status] ?? status}
    </Badge>
  );
}
