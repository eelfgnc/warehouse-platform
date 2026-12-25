import { Button } from '@mantine/core';
import { Link } from 'react-router-dom';
import { useCurrentUser } from '../auth/useCurrentUser';
import { PICKERS, STAFF_ORDERS_PATH, isPickable } from './staffAccess';
import type { StaffOrder } from './staffTypes';

/** The way to the picking screen. The UI only hides; the backend enforces (ADR-0008). */
export function PickOrderButton({ order }: { order: StaffOrder }) {
  const roles = useCurrentUser()?.roles ?? [];
  if (!isPickable(order) || !PICKERS.some((role) => roles.includes(role))) return null;
  return (
    <Button component={Link} to={`${STAFF_ORDERS_PATH}/${order.id}/pick`}>
      Pick this order
    </Button>
  );
}
