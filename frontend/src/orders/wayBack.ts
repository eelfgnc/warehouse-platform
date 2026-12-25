import { useLocation } from 'react-router-dom';
import { STAFF_ORDERS_PATH } from './staffAccess';

/**
 * Where packing and shipping lead back to: the work list the order was taken from (handed over as
 * `state.back`, with its filters), else the order.
 */
export function useWayBack(orderId: string) {
  const state = useLocation().state as { back?: unknown } | null;
  const back = state?.back;
  return typeof back === 'string' && back.startsWith(STAFF_ORDERS_PATH)
    ? { path: back, label: 'Back to the list' }
    : { path: `${STAFF_ORDERS_PATH}/${orderId}`, label: 'Back to the order' };
}
