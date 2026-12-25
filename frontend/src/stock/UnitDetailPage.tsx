import { Alert, Anchor, Button, Group, Stack, Table, Title } from '@mantine/core';
import type { ReactNode } from 'react';
import { Link, useLocation, useParams } from 'react-router-dom';
import { errorMessage } from '../api/problemMessages';
import { ErrorState } from '../components/ErrorState';
import { LoadingState } from '../components/LoadingState';
import { formatDateTime } from '../products/labels';
import { useUnit } from './api';
import { CAUSE_LABELS, STATUS_LABELS } from './labels';
import type { UnitHistoryEntry } from './types';
import { UnitStatusBadge } from './UnitStatusBadge';
import { Wrap } from './Wrap';

/** In the order the API returns it: oldest first. */
function History({ entries }: { entries: UnitHistoryEntry[] }) {
  return (
    <Table.ScrollContainer minWidth={340}>
      <Table aria-label="History" withTableBorder>
        <Table.Thead>
          <Table.Tr>
            <Table.Th>Date</Table.Th>
            <Table.Th>What happened</Table.Th>
            <Table.Th>Status before</Table.Th>
            <Table.Th>Status after</Table.Th>
          </Table.Tr>
        </Table.Thead>
        <Table.Tbody>
          {entries.map((entry, index) => (
            <Table.Tr key={index}>
              <Table.Td>{formatDateTime(entry.occurredAt)}</Table.Td>
              <Table.Td>{CAUSE_LABELS[entry.cause] ?? entry.cause}</Table.Td>
              <Table.Td>
                {entry.fromStatus ? (STATUS_LABELS[entry.fromStatus] ?? entry.fromStatus) : '-'}
              </Table.Td>
              <Table.Td>{STATUS_LABELS[entry.toStatus] ?? entry.toStatus}</Table.Td>
            </Table.Tr>
          ))}
        </Table.Tbody>
      </Table>
    </Table.ScrollContainer>
  );
}

/** UC-INVENTORY-002: one unit with its status history. */
export function UnitDetailPage({ basePath }: { basePath: string }) {
  const { unitId = '' } = useParams();
  const listSearch = (useLocation().state as { listSearch?: string } | null)?.listSearch ?? '';
  const query = useUnit(unitId);
  const unit = query.data;

  const back = (
    <Button component={Link} to={`${basePath}/units${listSearch}`} variant="default">
      Back to units
    </Button>
  );

  if (!unit) {
    return query.error ? (
      <Stack align="flex-start">
        <ErrorState message={errorMessage(query.error)} onRetry={() => void query.refetch()} />
        {back}
      </Stack>
    ) : (
      <LoadingState />
    );
  }

  const rows: [string, ReactNode][] = [
    [
      'Product',
      <Anchor key="product" component={Link} to={`/seller/products/${unit.productId}`}>
        {unit.sku ?? 'Details not known yet'}
      </Anchor>,
    ],
    ['Manufacturer serial', unit.manufacturerSerial ?? '-'],
    ['Last changed', formatDateTime(unit.updatedAt)],
  ];

  return (
    <Stack>
      <Group justify="space-between">
        <Group>
          <Title order={2}>{unit.barcode}</Title>
          <UnitStatusBadge status={unit.status} />
        </Group>
        {back}
      </Group>
      {query.error && (
        <Alert color="red" title="Could not refresh the unit" role="alert">
          {errorMessage(query.error)}
        </Alert>
      )}
      <Table variant="vertical" withTableBorder aria-label="Unit">
        <Table.Tbody>
          {rows.map(([name, value]) => (
            <Table.Tr key={name}>
              <Table.Th w={{ base: 120, sm: 220 }}>{name}</Table.Th>
              <Table.Td>
                <Wrap>{value}</Wrap>
              </Table.Td>
            </Table.Tr>
          ))}
        </Table.Tbody>
      </Table>
      <Title order={3}>History</Title>
      <History entries={unit.history} />
    </Stack>
  );
}
