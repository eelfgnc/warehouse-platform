import { Badge } from '@mantine/core';
import { LOT_STATUS_LABELS } from './labels';
import type { LotStatus } from './types';

const COLORS: Record<LotStatus, string> = {
  AWAITING_DECISION: 'yellow',
  DISPOSAL_REQUESTED: 'orange',
  RETURN_REQUESTED: 'blue',
  DISPOSED: 'dark',
  RETURNED: 'gray',
};

export function LotStatusBadge({ status }: { status: LotStatus }) {
  return (
    <Badge color={COLORS[status]} miw="max-content">
      {LOT_STATUS_LABELS[status] ?? status}
    </Badge>
  );
}
