import { Button, Stack, Title } from '@mantine/core';
import { notifications } from '@mantine/notifications';
import { useRef, useState } from 'react';
import { useNavigate, useParams } from 'react-router-dom';
import { errorMessage } from '../api/problemMessages';
import { ErrorState } from '../components/ErrorState';
import { LoadingState } from '../components/LoadingState';
import {
  useCreateWarehouse,
  useUpdateWarehouse,
  useWarehouse,
  WAREHOUSES_PATH,
  type Warehouse,
  type WarehouseInput,
} from './api';
import { WarehouseForm } from './WarehouseForm';

/** UC-WAREHOUSE-001 */
export function WarehouseCreatePage() {
  const navigate = useNavigate();
  const create = useCreateWarehouse();
  // Sending the same content again (e.g. after a lost connection) must not create a second warehouse.
  const attempt = useRef({ content: '', key: '' });

  const submit = async (input: WarehouseInput) => {
    const content = JSON.stringify(input);
    if (attempt.current.content !== content) {
      attempt.current = { content, key: crypto.randomUUID() };
    }
    const warehouse = await create.mutateAsync({ input, key: attempt.current.key });
    notifications.show({ message: `${warehouse.name} was created.` });
    void navigate(`${WAREHOUSES_PATH}/${warehouse.id}`, { replace: true });
  };

  return (
    <Stack>
      <Title order={2}>Create warehouse</Title>
      <WarehouseForm submitLabel="Create warehouse" cancelTo={WAREHOUSES_PATH} onSubmit={submit} />
    </Stack>
  );
}

/** UC-WAREHOUSE-003 */
export function WarehouseEditPage() {
  const { warehouseId = '' } = useParams();
  const query = useWarehouse(warehouseId);

  // Start from the current server state, not from a cached one with an old version. Once the form is
  // open, later background refetches must not replace it: the typed text is in it.
  const [opened, setOpened] = useState<Warehouse>();
  if (
    opened?.id !== warehouseId &&
    query.isSuccess &&
    query.isFetchedAfterMount &&
    !query.isFetching
  ) {
    setOpened(query.data);
  }

  if (opened?.id !== warehouseId) {
    return query.error && !query.isFetching ? (
      <ErrorState message={errorMessage(query.error)} onRetry={() => void query.refetch()} />
    ) : (
      <LoadingState />
    );
  }
  return (
    <Stack>
      <Title order={2}>Edit warehouse</Title>
      <EditForm
        key={warehouseId}
        loaded={opened}
        reload={async () => {
          const result = await query.refetch();
          return result.isSuccess ? result.data : undefined;
        }}
      />
    </Stack>
  );
}

interface EditFormProps {
  loaded: Warehouse;
  reload: () => Promise<Warehouse | undefined>;
}

function EditForm({ loaded, reload }: EditFormProps) {
  const navigate = useNavigate();
  // The edited version stays fixed: a background refetch must not turn a stale edit into a valid one.
  const [warehouse, setWarehouse] = useState(loaded);
  const update = useUpdateWarehouse(warehouse.id);
  const detail = `${WAREHOUSES_PATH}/${warehouse.id}`;

  return (
    <WarehouseForm
      key={warehouse.version}
      warehouse={warehouse}
      submitLabel="Save changes"
      cancelTo={detail}
      onSubmit={async (input) => {
        const saved = await update.mutateAsync({ input, version: warehouse.version });
        notifications.show({ message: `${saved.name} was saved.` });
        void navigate(detail, { replace: true });
      }}
      conflictAction={
        <Button
          variant="default"
          onClick={() =>
            void reload().then((current) => {
              if (current) {
                setWarehouse(current);
              } else {
                notifications.show({
                  color: 'red',
                  message: 'The warehouse could not be loaded. Please try again.',
                });
              }
            })
          }
        >
          Discard my changes and reload
        </Button>
      }
    />
  );
}
