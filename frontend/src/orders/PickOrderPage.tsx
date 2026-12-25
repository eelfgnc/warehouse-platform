import { Alert, Button, Stack, Title } from '@mantine/core';
import { useState } from 'react';
import { Link, useParams } from 'react-router-dom';
import { errorMessage } from '../api/problemMessages';
import { ErrorState } from '../components/ErrorState';
import { LoadingState } from '../components/LoadingState';
import { PickForm } from './PickForm';
import { STAFF_ORDERS_PATH } from './staffAccess';
import { useStaffOrder } from './staffApi';

/** UC-FULFILLMENT-010 */
export function PickOrderPage() {
  const { orderId = '' } = useParams();
  return <PickOrder key={orderId} orderId={orderId} />;
}

function PickOrder({ orderId }: { orderId: string }) {
  const query = useStaffOrder(orderId);
  const [loaded, setLoaded] = useState(false);
  const detailPath = `${STAFF_ORDERS_PATH}/${orderId}`;
  // not from the cache: the pick is entered against the order as it is now
  if (!loaded && query.data && query.isFetchedAfterMount && !query.isError) setLoaded(true);

  if (!loaded || !query.data) {
    return query.error && !query.isFetching ? (
      <Stack align="flex-start">
        <ErrorState message={errorMessage(query.error)} onRetry={() => void query.refetch()} />
        <Button component={Link} to={detailPath} variant="default">
          Back to the order
        </Button>
      </Stack>
    ) : (
      <LoadingState />
    );
  }

  const order = query.data;
  return (
    <Stack>
      <Title order={2}>Pick {order.orderNumber}</Title>
      {query.error && (
        <Alert color="red" title="Could not refresh the order" role="alert">
          {errorMessage(query.error)}
        </Alert>
      )}
      {order.pickList.length === 0 ? (
        <Stack align="flex-start">
          <Alert color="blue" role="alert" title="Nothing to pick">
            There is no pick list for this order.
          </Alert>
          <Button component={Link} to={detailPath} variant="default">
            Back to the order
          </Button>
        </Stack>
      ) : (
        <PickForm order={order} />
      )}
    </Stack>
  );
}
