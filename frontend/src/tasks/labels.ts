import type { TaskAssignment, TaskStatus, TaskType } from './types';

export const TYPE_LABELS: Record<TaskType, string> = {
  RECEIVING: 'Receiving',
  INSPECTION: 'Inspection',
  PUT_AWAY: 'Put away',
  PICKING: 'Picking',
  PACKING: 'Packing',
  DISPOSAL: 'Disposal',
};

export const STATUS_LABELS: Record<TaskStatus, string> = {
  UNASSIGNED: 'Unassigned',
  ASSIGNED: 'Assigned',
  IN_PROGRESS: 'In progress',
  COMPLETED: 'Completed',
  CANCELLED: 'Cancelled',
};

export const TYPES = Object.keys(TYPE_LABELS) as TaskType[];
export const OPEN_STATUSES: TaskStatus[] = ['UNASSIGNED', 'ASSIGNED', 'IN_PROGRESS'];

export const isOpenStatus = (status: TaskStatus): boolean => OPEN_STATUSES.includes(status);

export const REASON_LABELS: Record<TaskAssignment['reason'], string> = {
  TASK_CREATED: 'Task created',
  MANUAL: 'Assigned by hand',
  START_OF_DAY: 'Start of day',
  ABSENCE: 'Absence',
  ASSIGNEE_DEACTIVATED: 'Staff member deactivated',
  MEMBERSHIP_CHANGED: 'Warehouse membership changed',
  WORKER_AVAILABLE: 'Worker became available',
};

/** `NOT_ARRIVED` -> `Not arrived`; free text (which is not all capitals) stays as it is. */
export function humanize(value: string): string {
  if (!/^[A-Z0-9_]+$/.test(value)) return value;
  const words = value.replaceAll('_', ' ').toLowerCase();
  return words.charAt(0).toUpperCase() + words.slice(1);
}
