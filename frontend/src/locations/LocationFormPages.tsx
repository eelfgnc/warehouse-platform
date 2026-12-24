import { Button, Stack, Title } from '@mantine/core';
import { notifications } from '@mantine/notifications';
import { useRef, useState } from 'react';
import { Link, useNavigate, useParams, useSearchParams } from 'react-router-dom';
import { errorMessage } from '../api/problemMessages';
import { EmptyState } from '../components/EmptyState';
import { ErrorState } from '../components/ErrorState';
import { LoadingState } from '../components/LoadingState';
import { useWarehouse, useWarehouses } from '../warehouses/api';
import { useCreateLocation, useLocationDetail, useUpdateLocation } from './api';
import { LocationForm } from './LocationForm';
import { LOCATIONS_PATH } from './paths';
import type { Location, LocationInput } from './types';

const WAREHOUSE_SORT = ['code,asc'];

/** UC-WAREHOUSE-006 */
export function LocationCreatePage() {
  const navigate = useNavigate();
  const [params] = useSearchParams();
  const warehouses = useWarehouses(WAREHOUSE_SORT);
  const create = useCreateLocation();
  // Sending the same content again (e.g. after a lost answer) must not create a second location.
  const keys = useRef(new Map<string, string>());

  const submit = (input: LocationInput) => {
    const content = JSON.stringify(input);
    const key = keys.current.get(content) ?? crypto.randomUUID();
    keys.current.set(content, key);
    return create.mutateAsync({ input, key });
  };

  const active = warehouses.data?.filter((w) => w.active);
  const wanted = params.get('warehouseId');
  const preselected = active?.length === 1 ? active[0] : active?.find((w) => w.id === wanted);

  return (
    <Stack>
      <Title order={2}>Create location</Title>
      {!active ? (
        warehouses.error ? (
          <ErrorState
            message={errorMessage(warehouses.error)}
            onRetry={() => void warehouses.refetch()}
          />
        ) : (
          <LoadingState />
        )
      ) : active.length === 0 ? (
        <EmptyState
          title="No active warehouse"
          description="Locations can only be created in an active warehouse that you belong to."
          action={
            <Button component={Link} to={LOCATIONS_PATH} variant="default">
              Back to locations
            </Button>
          }
        />
      ) : (
        <LocationForm
          warehouses={active.map((w) => ({ value: w.id, label: `${w.code} - ${w.name}` }))}
          initialWarehouseId={preselected?.id}
          submitLabel="Create location"
          cancelTo={LOCATIONS_PATH}
          onSubmit={submit}
          onSaved={(location, stillOpen) => {
            notifications.show({ message: `${location.code} was created.` });
            if (stillOpen) void navigate(`${LOCATIONS_PATH}/${location.id}`, { replace: true });
          }}
        />
      )}
    </Stack>
  );
}

/** UC-WAREHOUSE-008 */
export function LocationEditPage() {
  const { locationId = '' } = useParams();
  return <EditLoader key={locationId} locationId={locationId} />;
}

function EditLoader({ locationId }: { locationId: string }) {
  const query = useLocationDetail(locationId);
  // Start from the current server state, not from a cached one with an old version. Once the form is
  // open, later refetches must not replace it: the typed input is in it.
  const [opened, setOpened] = useState<Location>();
  if (!opened && query.isSuccess && query.isFetchedAfterMount && !query.isFetching) {
    setOpened(query.data);
  }

  if (!opened) {
    return query.error && !query.isFetching ? (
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

  return (
    <Stack>
      <Title order={2}>Edit location {opened.code}</Title>
      <EditForm
        key={opened.version}
        location={opened}
        reload={async () => {
          const result = await query.refetch();
          if (result.isSuccess) {
            setOpened(result.data);
          } else {
            notifications.show({
              color: 'red',
              message: 'The location could not be loaded. Please try again.',
            });
          }
        }}
      />
    </Stack>
  );
}

function EditForm({ location, reload }: { location: Location; reload: () => Promise<void> }) {
  const navigate = useNavigate();
  const update = useUpdateLocation(location.id);
  const warehouse = useWarehouse(location.warehouseId).data;
  const detail = `${LOCATIONS_PATH}/${location.id}`;

  return (
    <LocationForm
      location={location}
      warehouses={[
        {
          value: location.warehouseId,
          label: warehouse ? `${warehouse.code} - ${warehouse.name}` : '—',
        },
      ]}
      submitLabel="Save changes"
      cancelTo={detail}
      onSubmit={(input) => update.mutateAsync({ input, version: location.version })}
      onSaved={(saved, stillOpen) => {
        notifications.show({ message: `${saved.code} was saved.` });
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
