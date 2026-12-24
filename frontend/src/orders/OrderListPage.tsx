import { Anchor, Button, Group, MultiSelect, Select, Stack, Title } from '@mantine/core';
import { Link, useNavigate } from 'react-router-dom';
import { DataTable, type DataTableColumn } from '../components/DataTable';
import { SearchInput } from '../components/SearchInput';
import { DateRangeFilter } from '../lists/DateRangeFilter';
import { dateFilter, multiFilter, singleFilter, useListState } from '../lists/useListState';
import { formatDateTime } from '../products/labels';
import { useOrders } from './api';
import { STATUS_OPTIONS, STATUSES, TYPE_LABELS, TYPE_OPTIONS, TYPES } from './labels';
import { OrderStatusBadge } from './OrderStatusBadge';
import type { OrderStatus, OrderSummary, OrderType } from './types';

const LIST_OPTIONS = {
  defaultSort: { field: 'createdAt', direction: 'desc' },
  allowedSortFields: ['createdAt'],
  filters: {
    status: multiFilter(STATUSES),
    type: singleFilter(TYPES),
    q: singleFilter(),
    createdFrom: dateFilter('start'),
    createdTo: dateFilter('end-exclusive'),
  },
} as const;

/** UC-FULFILLMENT-002: the seller's own orders. */
export function OrderListPage({ basePath }: { basePath: string }) {
  const navigate = useNavigate();
  const list = useListState(LIST_OPTIONS);
  const { status, type, q, createdFrom, createdTo } = list.filters;
  const orders = useOrders(list.query);
  const filtered = Boolean(status || type || q || createdFrom || createdTo);

  const columns: DataTableColumn<OrderSummary>[] = [
    {
      accessor: 'orderNumber',
      title: 'Number',
      noWrap: true,
      render: (o) => (
        <Anchor
          component={Link}
          to={`${basePath}/${o.id}`}
          onClick={(e: React.MouseEvent) => e.stopPropagation()}
        >
          {o.orderNumber}
        </Anchor>
      ),
    },
    {
      accessor: 'status',
      title: 'Status',
      noWrap: true,
      render: (o) => <OrderStatusBadge status={o.status} />,
    },
    { accessor: 'type', title: 'Type', render: (o) => TYPE_LABELS[o.type] ?? o.type },
    {
      accessor: 'externalOrderReference',
      title: 'External reference',
      render: (o) => o.externalOrderReference ?? '-',
    },
    { accessor: 'salesChannel', title: 'Sales channel', render: (o) => o.salesChannel ?? '-' },
    {
      accessor: 'recipient',
      title: 'Recipient',
      render: (o) => `${o.recipient.name} (${o.recipient.country})`,
    },
    { accessor: 'lineCount', title: 'Lines' },
    {
      accessor: 'createdAt',
      title: 'Created',
      sortable: true,
      render: (o) => formatDateTime(o.createdAt),
    },
    { accessor: 'updatedAt', title: 'Updated', render: (o) => formatDateTime(o.updatedAt) },
  ];

  return (
    <Stack>
      <Group justify="space-between">
        <Title order={2}>Orders</Title>
        <Button component={Link} to={`${basePath}/new`}>
          New order
        </Button>
      </Group>
      <Group align="flex-start">
        <SearchInput
          label="Search"
          placeholder="Full order number or external reference"
          value={q}
          onChange={(value) => list.setFilters({ q: value })}
        />
        <MultiSelect
          label="Status"
          placeholder={status ? undefined : 'All'}
          clearable
          data={STATUS_OPTIONS}
          value={status ?? []}
          onChange={(value) => list.setFilters({ status: value as OrderStatus[] })}
        />
        <Select
          label="Type"
          placeholder="All"
          clearable
          data={TYPE_OPTIONS}
          value={type ?? null}
          onChange={(value) => list.setFilters({ type: (value as OrderType | null) ?? undefined })}
        />
        <DateRangeFilter
          fromLabel="Created from"
          toLabel="Created to"
          value={{ from: createdFrom, to: createdTo }}
          onChange={({ from, to }) => list.setFilters({ createdFrom: from, createdTo: to })}
        />
      </Group>
      <DataTable
        label="Orders"
        columns={columns}
        data={orders.data}
        isLoading={orders.isLoading}
        isFetching={orders.isFetching}
        error={orders.error}
        onRetry={() => void orders.refetch()}
        onRowClick={(o) => void navigate(`${basePath}/${o.id}`)}
        emptyTitle={filtered ? 'No orders match the filters' : 'No orders yet'}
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
