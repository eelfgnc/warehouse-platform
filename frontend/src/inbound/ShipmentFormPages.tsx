import { Alert, Button, Stack, Title } from '@mantine/core';
import { notifications } from '@mantine/notifications';
import { useRef, useState } from 'react';
import { Link, useNavigate, useParams } from 'react-router-dom';
import { errorMessage } from '../api/problemMessages';
import { ErrorState } from '../components/ErrorState';
import { LoadingState } from '../components/LoadingState';
import { useCreateShipment, useShipment, useUpdateShipment } from './api';
import { ShipmentForm } from './ShipmentForm';
import type { Shipment, ShipmentInput } from './types';

/** UC-INBOUND-001 */
export function ShipmentCreatePage({ basePath }: { basePath: string }) {
  const navigate = useNavigate();
  const create = useCreateShipment();
  // Sending the same content again (e.g. after a lost answer) must not create a second shipment.
  const keys = useRef(new Map<string, string>());

  const submit = (input: ShipmentInput) => {
    const content = JSON.stringify(input);
    const key = keys.current.get(content) ?? crypto.randomUUID();
    keys.current.set(content, key);
    return create.mutateAsync({ input, key });
  };

  return (
    <Stack>
      <Title order={2}>New inbound shipment</Title>
      <ShipmentForm
        submitLabel="Save draft"
        cancelTo={basePath}
        onSubmit={submit}
        onSaved={(shipment, stillOpen) => {
          notifications.show({ message: `Draft ${shipment.shipmentNumber} was created.` });
          if (stillOpen) void navigate(`${basePath}/${shipment.id}`, { replace: true });
        }}
      />
    </Stack>
  );
}

/** UC-INBOUND-002 */
export function ShipmentEditPage({ basePath }: { basePath: string }) {
  const { shipmentId = '' } = useParams();
  return <EditLoader key={shipmentId} basePath={basePath} shipmentId={shipmentId} />;
}

function EditLoader({ basePath, shipmentId }: { basePath: string; shipmentId: string }) {
  const query = useShipment(shipmentId);
  // Start from the current server state, not from a cached copy with an old version. Once the form is
  // open, later refetches must not replace it: the typed input is in it.
  const [opened, setOpened] = useState<Shipment>();
  if (!opened && query.isSuccess && query.isFetchedAfterMount && !query.isFetching) {
    setOpened(query.data);
  }

  if (!opened) {
    return query.error && !query.isFetching ? (
      <Stack align="flex-start">
        <ErrorState message={errorMessage(query.error)} onRetry={() => void query.refetch()} />
        <Button component={Link} to={basePath} variant="default">
          Back to inbound shipments
        </Button>
      </Stack>
    ) : (
      <LoadingState />
    );
  }

  return (
    <Stack>
      <Title order={2}>Edit {opened.shipmentNumber}</Title>
      {opened.status === 'DRAFT' ? (
        <EditForm
          key={opened.version}
          basePath={basePath}
          shipment={opened}
          reload={async () => {
            const result = await query.refetch();
            if (result.isSuccess) {
              setOpened(result.data);
            } else {
              notifications.show({
                color: 'red',
                message: 'The shipment could not be loaded. Please try again.',
              });
            }
          }}
        />
      ) : (
        <Stack align="flex-start">
          <Alert color="blue" role="alert">
            Only a draft can be edited.
          </Alert>
          <Button component={Link} to={`${basePath}/${opened.id}`}>
            View the shipment
          </Button>
        </Stack>
      )}
    </Stack>
  );
}

interface EditFormProps {
  basePath: string;
  shipment: Shipment;
  reload: () => Promise<void>;
}

function EditForm({ basePath, shipment, reload }: EditFormProps) {
  const navigate = useNavigate();
  const update = useUpdateShipment(shipment.id);
  const detail = `${basePath}/${shipment.id}`;

  return (
    <ShipmentForm
      shipment={shipment}
      submitLabel="Save changes"
      cancelTo={detail}
      onSubmit={(input) => update.mutateAsync({ input, version: shipment.version })}
      onSaved={(saved, stillOpen) => {
        notifications.show({ message: `${saved.shipmentNumber} was saved.` });
        if (stillOpen) void navigate(detail, { replace: true });
      }}
      conflictAction={
        <Button variant="default" onClick={() => void reload()}>
          Discard my changes and reload
        </Button>
      }
    />
  );
}
