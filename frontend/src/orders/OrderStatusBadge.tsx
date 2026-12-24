import { Badge } from '@mantine/core';
import { STATUS_LABELS } from './labels';
import type { OrderStatus } from './types';

const COLORS: Record<OrderStatus, string> = {
  AWAITING_RESERVATION: 'blue',
  ON_HOLD: 'orange',
  READY_FOR_PICKING: 'cyan',
  PICKING: 'indigo',
  PICKED: 'violet',
  PACKED: 'grape',
  SHIPPED: 'green',
  CANCELLED: 'red',
};

export function OrderStatusBadge({ status }: { status: OrderStatus }) {
  return (
    <Badge color={COLORS[status]} miw="max-content">
      {STATUS_LABELS[status] ?? status}
    </Badge>
  );
}
