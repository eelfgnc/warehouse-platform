import { Badge } from '@mantine/core';
import { STATUS_LABELS } from './labels';
import type { TaskStatus } from './types';

const COLORS: Record<TaskStatus, string> = {
  UNASSIGNED: 'orange',
  ASSIGNED: 'blue',
  IN_PROGRESS: 'teal',
  COMPLETED: 'gray',
  CANCELLED: 'gray',
};

/** Unassigned is the only filled badge: a manager has to see it first. */
export function TaskStatusBadge({ status }: { status: TaskStatus }) {
  return (
    <Badge
      color={COLORS[status]}
      variant={status === 'UNASSIGNED' ? 'filled' : 'light'}
      size="lg"
      miw="max-content"
    >
      {STATUS_LABELS[status]}
    </Badge>
  );
}
