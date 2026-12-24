import { Anchor, Badge, Button, Group, MultiSelect, Stack, Title } from '@mantine/core';
import { Link, useNavigate } from 'react-router-dom';
import { DataTable, type DataTableColumn } from '../components/DataTable';
import { SearchInput } from '../components/SearchInput';
import { DateRangeFilter } from '../lists/DateRangeFilter';
import { dateFilter, multiFilter, singleFilter, useListState } from '../lists/useListState';
import { formatDateTime } from '../products/labels';
import { useShipments } from './api';
import { formatDate, STATUS_OPTIONS, STATUSES } from './labels';
import { ShipmentStatusBadge } from './ShipmentStatusBadge';
import type { ShipmentStatus, ShipmentSummary } from './types';

const LIST_OPTIONS = {
  defaultSort: { field: 'createdAt', direction: 'desc' },
  allowedSortFields: ['createdAt', 'expectedArrivalDate', 'shipmentNumber'],
  filters: {
    status: multiFilter(STATUSES),
    q: singleFilter(),
    createdFrom: dateFilter('start'),
    createdTo: dateFilter('end-exclusive'),
  },
} as const;

/** UC-INBOUND-006: the seller's own shipments. */
export function ShipmentListPage({ basePath }: { basePath: string }) {
  const navigate = useNavigate();
  const list = useListState(LIST_OPTIONS);
  const { status, q, createdFrom, createdTo } = list.filters;
  const shipments = useShipments(list.query);
  const filtered = Boolean(status || q || createdFrom || createdTo);

  const columns: DataTableColumn<ShipmentSummary>[] = [
    {
      accessor: 'shipmentNumber',
      title: 'Number',
      sortable: true,
      render: (s) => (
        <Anchor
          component={Link}
          to={`${basePath}/${s.id}`}
          onClick={(e: React.MouseEvent) => e.stopPropagation()}
        >
          {s.shipmentNumber}
        </Anchor>
      ),
    },
    {
      accessor: 'status',
      title: 'Status',
      render: (s) => (
        <Group gap="xs" wrap="nowrap">
          <ShipmentStatusBadge status={s.status} />
          {s.hasDiscrepancy && <Badge color="orange">Count difference</Badge>}
        </Group>
      ),
    },
    {
      accessor: 'expectedArrivalDate',
      title: 'Expected arrival',
      sortable: true,
      render: (s) => (s.expectedArrivalDate ? formatDate(s.expectedArrivalDate) : '-'),
    },
    { accessor: 'lineCount', title: 'Lines' },
    {
      accessor: 'totalExpectedQuantity',
      title: 'Expected units',
      render: (s) => s.totalExpectedQuantity.toLocaleString('en-US'),
    },
    {
      accessor: 'createdAt',
      title: 'Created',
      sortable: true,
      render: (s) => formatDateTime(s.createdAt),
    },
    {
      accessor: 'submittedAt',
      title: 'Submitted',
      render: (s) => (s.submittedAt ? formatDateTime(s.submittedAt) : '-'),
    },
    {
      accessor: 'completedAt',
      title: 'Completed',
      render: (s) => (s.completedAt ? formatDateTime(s.completedAt) : '-'),
    },
  ];

  return (
    <Stack>
      <Group justify="space-between">
        <Title order={2}>Inbound shipments</Title>
        <Button component={Link} to={`${basePath}/new`}>
          New shipment
        </Button>
      </Group>
      <Group align="flex-start">
        <SearchInput
          label="Search"
          placeholder="Start of the shipment number"
          value={q}
          onChange={(value) => list.setFilters({ q: value })}
        />
        <MultiSelect
          label="Status"
          placeholder={status ? undefined : 'All'}
          clearable
          data={STATUS_OPTIONS}
          value={status ?? []}
          onChange={(value) => list.setFilters({ status: value as ShipmentStatus[] })}
        />
        <DateRangeFilter
          fromLabel="Created from"
          toLabel="Created to"
          value={{ from: createdFrom, to: createdTo }}
          onChange={({ from, to }) => list.setFilters({ createdFrom: from, createdTo: to })}
        />
      </Group>
      <DataTable
        label="Inbound shipments"
        columns={columns}
        data={shipments.data}
        isLoading={shipments.isLoading}
        isFetching={shipments.isFetching}
        error={shipments.error}
        onRetry={() => void shipments.refetch()}
        onRowClick={(s) => void navigate(`${basePath}/${s.id}`)}
        emptyTitle={filtered ? 'No shipments match the filters' : 'No inbound shipments yet'}
        emptyAction={
          filtered ? (
            <Button variant="default" onClick={list.resetFilters}>
              Clear filters
            </Button>
          ) : undefined
        }
        {...list.tableProps}
      />
    </Stack>
  );
}
