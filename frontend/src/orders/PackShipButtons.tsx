import { Button } from '@mantine/core';
import { Link, useLocation } from 'react-router-dom';
import { useCurrentUser } from '../auth/useCurrentUser';
import { PICKERS, STAFF_ORDERS_PATH, isPackable, isShippable } from './staffAccess';
import type { StaffOrderSummary } from './staffTypes';

interface Props {
  order: Pick<StaffOrderSummary, 'id' | 'status' | 'orderNumber'>;
  /** In a work list: the step leads back to the list, and the button names its order. */
  inList?: boolean;
}

/**
 * The way to the packing and the shipping screen (UC-FULFILLMENT-011, 012: workers and managers,
 * not admins). The UI only hides; the backend enforces (ADR-0008).
 */
export function PackShipButtons({ order, inList = false }: Props) {
  const roles = useCurrentUser()?.roles ?? [];
  const location = useLocation();
  const step = isPackable(order) ? 'pack' : isShippable(order) ? 'ship' : undefined;
  if (!step || !PICKERS.some((role) => roles.includes(role))) return null;
  const verb = step === 'pack' ? 'Pack' : 'Ship';
  return (
    <Button
      component={Link}
      to={`${STAFF_ORDERS_PATH}/${order.id}/${step}`}
      state={inList ? { back: `${location.pathname}${location.search}` } : undefined}
      aria-label={inList ? `${verb} ${order.orderNumber}` : undefined}
      // the row around it opens the order
      onClick={(event: React.MouseEvent) => event.stopPropagation()}
    >
      {inList ? verb : `${verb} this order`}
    </Button>
  );
}
