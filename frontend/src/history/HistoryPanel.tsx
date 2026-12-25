import { Button, Group, Stack, Text, Title } from '@mantine/core';
import { useDisclosure } from '@mantine/hooks';
import { useState } from 'react';
import { DataTable, type DataTableColumn, type TableState } from '../components/DataTable';
import { formatDateTime } from '../products/labels';
import { useHistory, type HistoryEntry } from './api';
import { actionLabel, actorLabel } from './labels';

interface HistoryPanelProps {
  resourceId: string;
  /**
   * The audit resource type, e.g. `FULFILLMENT_ORDER`. Leave it out when the history of one record
   * is kept under more than one type with the same ID (a product and its low-stock threshold).
   */
  resourceType?: string;
}

const COLUMNS: DataTableColumn<HistoryEntry>[] = [
  { accessor: 'occurredAt', title: 'When', render: (entry) => formatDateTime(entry.occurredAt) },
  { accessor: 'action', title: 'What happened', render: (entry) => actionLabel(entry.action) },
  { accessor: 'actorRoles', title: 'Done by', render: (entry) => actorLabel(entry.actorRoles) },
];

/**
 * UC-ACTIVITY-002: the history of one of the seller's records, for seller screens only. It is read
 * when the seller opens it, so a failure never touches the rest of the page.
 */
export function HistoryPanel(props: HistoryPanelProps) {
  const [opened, { toggle }] = useDisclosure();
  return (
    <Stack component="section" aria-label="History">
      <Group justify="space-between">
        <Title order={3}>History</Title>
        <Button variant="default" aria-expanded={opened} onClick={toggle}>
          {opened ? 'Hide history' : 'Show history'}
        </Button>
      </Group>
      {/* The key starts another record on its first page, without the rows of the previous one. */}
      {opened && <History key={`${props.resourceType}/${props.resourceId}`} {...props} />}
    </Stack>
  );
}

function History({ resourceId, resourceType }: HistoryPanelProps) {
  const [state, setState] = useState<TableState>({
    page: 0,
    size: 10,
    sort: { field: 'occurredAt', direction: 'desc' },
  });
  const query = useHistory({
    resourceType,
    resourceId,
    page: state.page,
    size: state.size,
    sort: ['occurredAt,desc'],
  });

  return (
    <Stack gap="xs">
      <Group justify="space-between">
        {/* Entries arrive through events, some time after the action itself. */}
        <Text size="sm" c="dimmed">
          New activity can take a few seconds to appear.
        </Text>
        {/* After a failure without rows the error state has its own "Try again". */}
        {query.data && (
          <Button variant="default" loading={query.isFetching} onClick={() => void query.refetch()}>
            Refresh history
          </Button>
        )}
      </Group>
      <DataTable
        label="History entries"
        columns={COLUMNS}
        data={query.data}
        state={state}
        onStateChange={setState}
        isLoading={query.isLoading}
        isFetching={query.isFetching}
        error={query.error}
        onRetry={() => void query.refetch()}
        emptyTitle="No history yet"
      />
    </Stack>
  );
}
