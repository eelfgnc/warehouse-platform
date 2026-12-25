import { Alert, Button, Stack, Title } from '@mantine/core';
import { useState, type ReactNode } from 'react';
import { Link, useParams } from 'react-router-dom';
import { errorMessage } from '../api/problemMessages';
import { ErrorState } from '../components/ErrorState';
import { LoadingState } from '../components/LoadingState';
import { useStaffOrder } from './staffApi';
import type { StaffOrder } from './staffTypes';
import { useWayBack } from './wayBack';

interface Props {
  title: string;
  children: (order: StaffOrder) => ReactNode;
}

/** A page on which one step of the order in the address is recorded. */
export function OrderStepPage(props: Props) {
  const { orderId = '' } = useParams();
  return <OrderStep key={orderId} orderId={orderId} {...props} />;
}

function OrderStep({ orderId, title, children }: Props & { orderId: string }) {
  const query = useStaffOrder(orderId);
  const [loaded, setLoaded] = useState(false);
  const back = useWayBack(orderId);
  // not from the cache: the step is recorded against the order as it is now
  if (!loaded && query.data && query.isFetchedAfterMount && !query.isError) setLoaded(true);

  if (!loaded || !query.data) {
    return query.error && !query.isFetching ? (
      <Stack align="flex-start">
        <ErrorState message={errorMessage(query.error)} onRetry={() => void query.refetch()} />
        <Button component={Link} to={back.path} variant="default">
          {back.label}
        </Button>
      </Stack>
    ) : (
      <LoadingState />
    );
  }

  return (
    <Stack>
      <Title order={2}>
        {title} {query.data.orderNumber}
      </Title>
      {query.error && (
        <Alert color="red" title="Could not refresh the order" role="alert">
          {errorMessage(query.error)}
        </Alert>
      )}
      {children(query.data)}
    </Stack>
  );
}
