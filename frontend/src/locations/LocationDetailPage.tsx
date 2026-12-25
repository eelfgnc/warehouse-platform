import { Alert, Button, Group, Modal, Stack, Table, Text, Title } from '@mantine/core';
import { notifications } from '@mantine/notifications';
import { useState } from 'react';
import { Link, useParams } from 'react-router-dom';
import { errorMessage } from '../api/problemMessages';
import { ErrorState } from '../components/ErrorState';
import { LoadingState } from '../components/LoadingState';
import { formatDateTime } from '../products/labels';
import { ProductStatus } from '../products/ProductStatus';
import { STAFF_STOCK_PATH, STAFF_UNITS_PATH } from '../stock/staffPaths';
import { useWarehouse } from '../warehouses/api';
import { useCanMaintainLocations } from './access';
import { useLocationAction, useLocationDetail } from './api';
import { TYPE_LABELS } from './labels';
import { codeOf, isUnconfirmed } from '../api/outcome';
import { NOT_EMPTY_HINT, STOCK_CHECK_HINT } from './outcome';
import { LOCATIONS_PATH } from './paths';
import type { Location, LocationAction } from './types';

interface ActionTexts {
  button: string;
  effect: string;
  past: string;
}

const ACTIONS: Record<LocationAction, ActionTexts> = {
  deactivate: {
    button: 'Deactivate',
    effect:
      'No goods can be put away, quarantined or reserved here any more. A location that still holds stock cannot be deactivated.',
    past: 'deactivated',
  },
  reactivate: {
    button: 'Reactivate',
    effect: 'The location can be used again.',
    past: 'reactivated',
  },
};

/** UC-WAREHOUSE-007, with the actions of UC-WAREHOUSE-009 */
export function LocationDetailPage() {
  const { locationId = '' } = useParams();
  return <LocationView key={locationId} locationId={locationId} />;
}

function LocationView({ locationId }: { locationId: string }) {
  const query = useLocationDetail(locationId);
  const location = query.data;

  if (!location) {
    return query.error ? (
      <Stack align="center">
        <ErrorState message={errorMessage(query.error)} onRetry={() => void query.refetch()} />
        <Button component={Link} to={LOCATIONS_PATH} variant="default">
          Back to locations
        </Button>
      </Stack>
    ) : (
      <LoadingState />
    );
  }
  return <LocationCard location={location} />;
}

function LocationCard({ location }: { location: Location }) {
  const canMaintain = useCanMaintainLocations();
  const warehouse = useWarehouse(location.warehouseId).data;
  const change = useLocationAction();
  // Kept while the dialog is open, even if a reload shows that someone else changed the location.
  const [action, setAction] = useState<LocationAction>();

  const open = (next: LocationAction) => {
    change.reset();
    setAction(next);
  };
  const close = () => setAction(undefined);

  const texts = action && ACTIONS[action];
  const reached = action !== undefined && location.active === (action === 'reactivate');
  // the failed attempt, or someone else, has done it after all
  const done = reached && !change.isPending && !change.isSuccess;
  // known before asking the server, which would answer WAREHOUSE_INACTIVE
  const inactiveWarehouse = action === 'reactivate' && warehouse?.active === false;
  const unconfirmed = change.isError && isUnconfirmed(change.error);
  const errorCode = codeOf(change.error);

  const confirm = (chosen: LocationAction) =>
    change.mutate(
      { location, action: chosen },
      {
        onSuccess: (saved) => {
          close();
          notifications.show({ message: `${saved.code} was ${ACTIONS[chosen].past}.` });
        },
      },
    );

  const rows: [string, string][] = [
    ['Code', location.code],
    ['Warehouse', warehouse ? `${warehouse.code} - ${warehouse.name}` : '—'],
    ['Type', TYPE_LABELS[location.type]],
    ['Created', formatDateTime(location.createdAt)],
    ['Last changed', formatDateTime(location.updatedAt)],
  ];
  const possible: LocationAction = location.active ? 'deactivate' : 'reactivate';

  return (
    <Stack>
      <Group justify="space-between">
        <Group>
          <Title order={2}>Location {location.code}</Title>
          <ProductStatus active={location.active} />
        </Group>
        <Group>
          <Button component={Link} to={LOCATIONS_PATH} variant="default">
            Back to locations
          </Button>
          <Button
            component={Link}
            to={`${STAFF_STOCK_PATH}?locationId=${location.id}`}
            variant="default"
          >
            View stock
          </Button>
          <Button
            component={Link}
            to={`${STAFF_UNITS_PATH}?locationId=${location.id}`}
            variant="default"
          >
            View units
          </Button>
          {canMaintain && (
            <>
              <Button component={Link} to={`${LOCATIONS_PATH}/${location.id}/edit`}>
                Edit
              </Button>
              <Button variant="default" onClick={() => open(possible)}>
                {ACTIONS[possible].button}
              </Button>
            </>
          )}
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
        // while the request runs the dialog stays open, so its result is always shown
        onClose={() => {
          if (!change.isPending) close();
        }}
        title={texts && `${texts.button} location ${location.code}`}
        closeButtonProps={{ size: 'xl', 'aria-label': 'Close dialog' }}
      >
        {action && texts && (
          <Stack>
            {done ? (
              <Alert color="blue" role="alert">
                This location is already {location.active ? 'active' : 'inactive'}. There is nothing
                left to do.
              </Alert>
            ) : inactiveWarehouse ? (
              <Alert color="yellow" role="alert">
                The warehouse of this location is deactivated. Reactivate the warehouse first.
              </Alert>
            ) : (
              change.error && (
                <Alert
                  color="red"
                  role="alert"
                  title={
                    unconfirmed
                      ? `We could not confirm that the location was ${texts.past}`
                      : `The location was not ${texts.past}`
                  }
                >
                  <Stack gap="xs">
                    <span>{errorMessage(change.error)}</span>
                    {errorCode === 'LOCATION_NOT_EMPTY' && <span>{NOT_EMPTY_HINT}</span>}
                    {action === 'deactivate' && errorCode === 'SERVICE_UNAVAILABLE' && (
                      <span>{STOCK_CHECK_HINT}</span>
                    )}
                    {unconfirmed && <span>Check the location before you try again.</span>}
                  </Stack>
                </Alert>
              )
            )}
            <Text>{texts.effect}</Text>
            <Group justify="flex-end">
              <Button variant="default" disabled={change.isPending} onClick={close}>
                Cancel
              </Button>
              <Button
                color={action === 'deactivate' ? 'red' : undefined}
                disabled={done || inactiveWarehouse}
                loading={change.isPending}
                onClick={() => confirm(action)}
              >
                Confirm
              </Button>
            </Group>
          </Stack>
        )}
      </Modal>
    </Stack>
  );
}
