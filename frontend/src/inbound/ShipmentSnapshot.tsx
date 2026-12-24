import { Button, Stack } from '@mantine/core';
import { useState, type ReactNode } from 'react';
import { Link } from 'react-router-dom';
import { errorMessage } from '../api/problemMessages';
import { ErrorState } from '../components/ErrorState';
import { LoadingState } from '../components/LoadingState';
import { useStaffShipment } from './staffApi';
import type { StaffShipment } from './types';

export interface Snapshot {
  /** What the form was opened with. */
  seen: StaffShipment;
  /** As last read from the server. */
  current: StaffShipment;
  detailPath: string;
  /** Takes over the current state, which starts the form again. */
  reload: () => void;
}

/**
 * Reads the shipment a command is entered for. Later reads must not change the fields under the
 * worker's hands, so the form gets the state it was opened with.
 */
export function ShipmentSnapshot({
  shipmentId,
  detailPath,
  children,
}: {
  shipmentId: string;
  detailPath: string;
  children: (snapshot: Snapshot) => ReactNode;
}) {
  const query = useStaffShipment(shipmentId);
  const current = query.data;
  const [seen, setSeen] = useState<StaffShipment>();
  // not from the cache: a command is entered against the shipment as it is now
  if (!seen && current && query.isFetchedAfterMount && !query.isError) setSeen(current);

  if (!seen) {
    return query.error && !query.isFetching ? (
      <Stack align="flex-start">
        <ErrorState message={errorMessage(query.error)} onRetry={() => void query.refetch()} />
        <Button component={Link} to={detailPath} variant="default">
          Back to the shipment
        </Button>
      </Stack>
    ) : (
      <LoadingState />
    );
  }

  const latest = current ?? seen;
  return children({ seen, current: latest, detailPath, reload: () => setSeen(latest) });
}
