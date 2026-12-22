import { Anchor, Button, Group, Select, Stack, Title } from '@mantine/core';
import { Link, useNavigate } from 'react-router-dom';
import { DataTable, type DataTableColumn } from '../components/DataTable';
import { singleFilter, useListState } from '../lists/useListState';
import { formatDateTime } from '../products/labels';
import { useWarehouses, WAREHOUSES_PATH, type Warehouse } from './api';
import { WarehouseBadges } from './WarehouseBadges';

const LIST_OPTIONS = {
  defaultSort: { field: 'code', direction: 'asc' },
  allowedSortFields: ['code', 'name', 'createdAt'],
  filters: { status: singleFilter(['active', 'inactive'] as const) },
} as const;

const COLUMNS: DataTableColumn<Warehouse>[] = [
  {
    accessor: 'code',
    title: 'Code',
    sortable: true,
    render: (w) => (
      <Anchor
        component={Link}
        to={`${WAREHOUSES_PATH}/${w.id}`}
        onClick={(e: React.MouseEvent) => e.stopPropagation()}
      >
        {w.code}
      </Anchor>
    ),
  },
  { accessor: 'name', title: 'Name', sortable: true },
  { accessor: 'city', title: 'City', render: (w) => `${w.address.city}, ${w.address.country}` },
  { accessor: 'timeZone', title: 'Time zone' },
  { accessor: 'active', title: 'Status', render: (w) => <WarehouseBadges warehouse={w} /> },
  {
    accessor: 'createdAt',
    title: 'Created',
    sortable: true,
    render: (w) => formatDateTime(w.createdAt),
  },
];

/** UC-WAREHOUSE-002 */
export function WarehouseListPage() {
  const navigate = useNavigate();
  const list = useListState(LIST_OPTIONS);
  const { status } = list.filters;
  const { page = 0, size = 20, sort } = list.query;
  const warehouses = useWarehouses(sort);
  const matching = warehouses.data?.filter((w) => !status || w.active === (status === 'active'));

  return (
    <Stack>
      <Group justify="space-between">
        <Title order={2}>Warehouses</Title>
        <Button component={Link} to={`${WAREHOUSES_PATH}/new`}>
          Create warehouse
        </Button>
      </Group>
      <Group>
        <Select
          label="Status"
          placeholder="All"
          clearable
          data={[
            { value: 'active', label: 'Active' },
            { value: 'inactive', label: 'Inactive' },
          ]}
          value={status ?? null}
          onChange={(value) => list.setFilters({ status: (value ?? undefined) as typeof status })}
        />
      </Group>
      <DataTable
        label="Warehouses"
        columns={COLUMNS}
        data={
          matching && {
            content: matching.slice(page * size, (page + 1) * size),
            page: {
              number: page,
              size,
              totalElements: matching.length,
              totalPages: Math.ceil(matching.length / size),
            },
          }
        }
        isLoading={warehouses.isLoading}
        isFetching={warehouses.isFetching}
        error={warehouses.error}
        onRetry={() => void warehouses.refetch()}
        onRowClick={(w) => void navigate(`${WAREHOUSES_PATH}/${w.id}`)}
        emptyTitle={status ? 'No warehouses match the filter' : 'No warehouses yet'}
        emptyAction={
          status ? (
            <Button variant="default" onClick={list.resetFilters}>
              Clear filter
            </Button>
          ) : undefined
        }
        {...list.tableProps}
      />
    </Stack>
  );
}
