import { STAFF_SHIPMENTS_PATH } from '../inbound/access';
import { STAFF_ORDERS_PATH } from '../orders/staffAccess';
import type { TaskStatus, TaskType } from './types';

export const TASKS_PATH = '/warehouse/tasks';

export interface TaskLink {
  to: string;
  label: string;
}

const shipment = (id: string) => `${STAFF_SHIPMENTS_PATH}/${encodeURIComponent(id)}`;
const order = (id: string) => `${STAFF_ORDERS_PATH}/${encodeURIComponent(id)}`;

/**
 * Where the work of a task type is done, and where its source can be looked at. The one place to
 * change when a screen is added (disposal has none yet, #147).
 */
const SCREENS: Record<
  TaskType,
  { work?: (sourceId: string) => TaskLink; source?: (sourceId: string) => TaskLink }
> = {
  RECEIVING: {
    work: (id) => ({ to: `${shipment(id)}/receive`, label: 'Record receipt' }),
    source: (id) => ({ to: shipment(id), label: 'View shipment' }),
  },
  INSPECTION: {
    work: (id) => ({ to: `${shipment(id)}/inspect`, label: 'Inspect shipment' }),
    source: (id) => ({ to: shipment(id), label: 'View shipment' }),
  },
  PUT_AWAY: {
    work: (id) => ({ to: `${shipment(id)}/put-away`, label: 'Put away' }),
    source: (id) => ({ to: shipment(id), label: 'View shipment' }),
  },
  PICKING: {
    work: (id) => ({ to: `${order(id)}/pick`, label: 'Pick order' }),
    source: (id) => ({ to: order(id), label: 'Open order and pick list' }),
  },
  PACKING: {
    work: (id) => ({ to: `${order(id)}/pack`, label: 'Pack order' }),
    source: (id) => ({ to: order(id), label: 'View order' }),
  },
  DISPOSAL: {},
};

/**
 * The link of a task: the work screen while the task is open and the user may do the work
 * (admins may not, UC-INBOUND-008 to 010, UC-FULFILLMENT-010 and 011), otherwise the screen of its source.
 */
export function taskLink(
  task: { type: TaskType; status: TaskStatus; sourceId: string },
  canWork: boolean,
): TaskLink | undefined {
  const { work, source } = SCREENS[task.type];
  const open = task.status === 'ASSIGNED' || task.status === 'IN_PROGRESS';
  return (open && canWork ? work : source)?.(task.sourceId);
}
