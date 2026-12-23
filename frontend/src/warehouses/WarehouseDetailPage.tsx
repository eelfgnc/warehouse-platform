import { Alert, Button, Group, Modal, Stack, Table, Text, Title } from '@mantine/core';
import { notifications } from '@mantine/notifications';
import { useIsMutating } from '@tanstack/react-query';
import { useState } from 'react';
import { Link, useParams } from 'react-router-dom';
import { formatAddress } from '../address/address';
import { errorMessage, messageForCode } from '../api/problemMessages';
import { ErrorState } from '../components/ErrorState';
import { LoadingState } from '../components/LoadingState';
import { formatDateTime } from '../products/labels';
import {
  useWarehouse,
  useWarehouseAction,
  WAREHOUSES_PATH,
  type Warehouse,
  type WarehouseAction,
} from './api';
import { WarehouseBadges } from './WarehouseBadges';

interface ActionTexts {
  button: string;
  title: string;
  effect: string;
  success: string;
  /** Whether the warehouse already is in the state the action leads to. */
  done: (w: Warehouse) => boolean;
}

const ACTIONS: Record<WarehouseAction, ActionTexts> = {
  deactivate: {
    button: 'Deactivate',
    title: 'Deactivate warehouse',
    effect:
      'New locations, staff members, inbound shipments and task assignments are no longer possible here. Existing data and assigned tasks stay.',
    success: 'is now inactive.',
    done: (w) => !w.active,
  },
  reactivate: {
    button: 'Reactivate',
    title: 'Reactivate warehouse',
    effect: 'The warehouse can be used again, and its waiting tasks are assigned.',
    success: 'is now active.',
    done: (w) => w.active,
  },
  'make-default-for-inbound': {
    button: 'Make inbound default',
    title: 'Make inbound default',
    effect:
      'New inbound shipments are sent to this warehouse. Existing shipments keep their warehouse.',
    success: 'receives new inbound shipments now.',
    done: (w) => w.defaultForInbound,
  },
};

/** UC-WAREHOUSE-002, with the actions of UC-WAREHOUSE-004 and UC-WAREHOUSE-005 */
export function WarehouseDetailPage() {
  const { warehouseId = '' } = useParams();
  const query = useWarehouse(warehouseId);
  // Kept while the dialog is open, even if a reload shows that someone else changed the warehouse.
  const [action, setAction] = useState<WarehouseAction>();
  const changing = useIsMutating() > 0;
  const warehouse = query.data;

  if (!warehouse) {
    return query.error ? (
      <ErrorState message={errorMessage(query.error)} onRetry={() => void query.refetch()} />
    ) : (
      <LoadingState />
    );
  }

  const rows: [string, string][] = [
    ['Code', warehouse.code],
    ['Address', formatAddress(warehouse.address)],
    ['Time zone', warehouse.timeZone],
    ['Start of day', warehouse.dayStartTime],
    ['Created', formatDateTime(warehouse.createdAt)],
    ['Last changed', formatDateTime(warehouse.updatedAt)],
  ];
  const possible: WarehouseAction[] = warehouse.active
    ? warehouse.defaultForInbound
      ? ['deactivate']
      : ['make-default-for-inbound', 'deactivate']
    : ['reactivate'];
  const close = () => setAction(undefined);
  // while the request runs the dialog stays open, so its result is always shown
  const closeIfIdle = () => {
    if (!changing) {
      close();
    }
  };

  return (
    <Stack>
      <Group justify="space-between">
        <Group>
          <Title order={2}>{warehouse.name}</Title>
          <WarehouseBadges warehouse={warehouse} />
        </Group>
        <Group>
          <Button component={Link} to={WAREHOUSES_PATH} variant="default">
            Back to warehouses
          </Button>
          <Button component={Link} to={`${WAREHOUSES_PATH}/${warehouse.id}/edit`}>
            Edit
          </Button>
          {possible.map((a) => (
            <Button key={a} variant="default" onClick={() => setAction(a)}>
              {ACTIONS[a].button}
            </Button>
          ))}
        </Group>
      </Group>
      <Table variant="vertical" withTableBorder>
        <Table.Tbody>
          {rows.map(([label, value]) => (
            <Table.Tr key={label}>
              <Table.Th w={220}>{label}</Table.Th>
              <Table.Td>{value}</Table.Td>
            </Table.Tr>
          ))}
        </Table.Tbody>
      </Table>
      <Modal
        opened={action !== undefined}
        onClose={closeIfIdle}
        title={action && ACTIONS[action].title}
      >
        {action && <ActionDialog warehouse={warehouse} action={action} onClose={close} />}
      </Modal>
    </Stack>
  );
}

interface ActionDialogProps {
  warehouse: Warehouse;
  action: WarehouseAction;
  onClose: () => void;
}

function ActionDialog({ warehouse, action, onClose }: ActionDialogProps) {
  const change = useWarehouseAction();
  const texts = ACTIONS[action];
  const settled = !change.isPending && !change.isSuccess;
  const alreadyDone = settled && texts.done(warehouse);
  // known before asking the server, which would answer DEFAULT_WAREHOUSE_REQUIRED
  const needsOtherDefault = settled && action === 'deactivate' && warehouse.defaultForInbound;

  const confirm = () =>
    change.mutate(
      { warehouse, action },
      {
        onSuccess: (changed) => {
          onClose();
          notifications.show({ message: `${changed.name} ${texts.success}` });
        },
      },
    );

  return (
    <Stack>
      {alreadyDone ? (
        <Alert color="blue" role="alert">
          Someone else already did this. There is nothing left to do.
        </Alert>
      ) : needsOtherDefault ? (
        <Alert color="yellow" role="alert">
          {messageForCode('DEFAULT_WAREHOUSE_REQUIRED')} Open the other warehouse and choose
          &quot;Make inbound default&quot;.
        </Alert>
      ) : (
        change.error && (
          <Alert color="red" role="alert">
            {errorMessage(change.error)}
          </Alert>
        )
      )}
      <Text>{texts.effect}</Text>
      <Group justify="flex-end">
        <Button variant="default" disabled={change.isPending} onClick={onClose}>
          Cancel
        </Button>
        <Button
          color={action === 'deactivate' ? 'red' : undefined}
          disabled={alreadyDone || needsOtherDefault}
          loading={change.isPending}
          onClick={confirm}
        >
          Confirm
        </Button>
      </Group>
    </Stack>
  );
}
