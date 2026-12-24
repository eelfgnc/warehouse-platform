import { Button, Stack, Title } from '@mantine/core';
import { useState } from 'react';
import { Link, useParams } from 'react-router-dom';
import { errorMessage } from '../api/problemMessages';
import { ErrorState } from '../components/ErrorState';
import { LoadingState } from '../components/LoadingState';
import { STAFF_SHIPMENTS_PATH } from './access';
import { ReceiptForm } from './ReceiptForm';
import { useStaffShipment } from './staffApi';
import type { StaffShipment } from './types';

/** UC-INBOUND-008 */
export function ReceiveShipmentPage() {
  const { shipmentId = '' } = useParams();
  return <ReceiveLoader key={shipmentId} shipmentId={shipmentId} />;
}

function ReceiveLoader({ shipmentId }: { shipmentId: string }) {
  const query = useStaffShipment(shipmentId);
  const current = query.data;
  // What the form was opened with; later reads must not change the fields under the worker's hands.
  const [seen, setSeen] = useState<StaffShipment>();
  // not from the cache: a receipt is counted against the shipment as it is now
  if (!seen && current && query.isFetchedAfterMount && !query.isError) setSeen(current);

  const detailPath = `${STAFF_SHIPMENTS_PATH}/${shipmentId}`;
  const back = (
    <Button component={Link} to={detailPath} variant="default">
      Back to the shipment
    </Button>
  );

  if (!seen) {
    return query.error && !query.isFetching ? (
      <Stack align="flex-start">
        <ErrorState message={errorMessage(query.error)} onRetry={() => void query.refetch()} />
        {back}
      </Stack>
    ) : (
      <LoadingState />
    );
  }

  const latest = current ?? seen;
  return (
    <Stack>
      <Title order={2}>Receive {seen.shipmentNumber}</Title>
      <ReceiptForm
        // a newer version has to be taken over on purpose and starts the count again
        key={seen.version}
        shipment={seen}
        current={latest}
        detailPath={detailPath}
        onReload={() => setSeen(latest)}
      />
    </Stack>
  );
}
