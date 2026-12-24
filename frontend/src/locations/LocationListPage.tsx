import { Alert, Anchor, Button, Group, Select, Stack, Title } from '@mantine/core';
import { Link, useNavigate } from 'react-router-dom';
import { errorMessage } from '../api/problemMessages';
import { DataTable, type DataTableColumn } from '../components/DataTable';
import { SearchInput } from '../components/SearchInput';
import { singleFilter, useListState } from '../lists/useListState';
import { formatDateTime } from '../products/labels';
import { ProductStatus } from '../products/ProductStatus';
import { useWarehouses } from '../warehouses/api';
import { useCanMaintainLocations } from './access';
import { useLocations } from './api';
import { LOCATION_TYPES, TYPE_LABELS, TYPE_OPTIONS } from './labels';
import classes from './locations.module.css';
import { LOCATIONS_PATH } from './paths';
import type { Location } from './types';

const LIST_OPTIONS = {
  defaultSort: { field: 'code', direction: 'asc' },
  allowedSortFields: ['code', 'type', 'createdAt'],
  filters: {
    warehouseId: singleFilter(),
    type: singleFilter(LOCATION_TYPES),
    q: singleFilter(),
    active: singleFilter(['true', 'false'] as const),
  },
} as const;

const UUID = /^[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}$/i;
const WAREHOUSE_SORT = ['code,asc'];
// an "all" entry instead of a clear button, which would be too small to touch
const ALL = '';

/** UC-WAREHOUSE-007 */
export function LocationListPage() {
  const navigate = useNavigate();
  const canMaintain = useCanMaintainLocations();
  const list = useListState(LIST_OPTIONS);
  const { type, q, active } = list.filters;
  const warehouseId = UUID.test(list.filters.warehouseId ?? '')
    ? list.filters.warehouseId
    : undefined;
  const { page, size, sort } = list.query;
  const warehouses = useWarehouses(WAREHOUSE_SORT);
  const locations = useLocations({
    page,
    size,
    sort,
    warehouseId,
    type: type && [type],
    q,
    active: active === undefined ? undefined : active === 'true',
  });
  const filtered = Boolean(warehouseId || type || q || active);
  const codes = new Map(warehouses.data?.map((w) => [w.id, w.code]));

  const columns: DataTableColumn<Location>[] = [
    {
      accessor: 'code',
      title: 'Code',
      sortable: true,
      render: (l) => (
        <Anchor
          component={Link}
          to={`${LOCATIONS_PATH}/${l.id}`}
          className={classes.rowLink}
          onClick={(e: React.MouseEvent) => e.stopPropagation()}
        >
          {l.code}
        </Anchor>
      ),
    },
    { accessor: 'warehouseId', title: 'Warehouse', render: (l) => codes.get(l.warehouseId) ?? '—' },
    { accessor: 'type', title: 'Type', sortable: true, render: (l) => TYPE_LABELS[l.type] },
    { accessor: 'active', title: 'Status', render: (l) => <ProductStatus active={l.active} /> },
    {
      accessor: 'createdAt',
      title: 'Created',
      sortable: true,
      render: (l) => formatDateTime(l.createdAt),
    },
  ];

  const createButton = canMaintain ? (
    <Button
      component={Link}
      to={`${LOCATIONS_PATH}/new${warehouseId ? `?warehouseId=${warehouseId}` : ''}`}
    >
      Create location
    </Button>
  ) : undefined;

  return (
    <Stack>
      <Group justify="space-between">
        <Title order={2}>Locations</Title>
        {createButton}
      </Group>
      {warehouses.error && (
        <Alert color="red" role="alert" title="The warehouses could not be loaded">
          <Stack gap="xs" align="flex-start">
            {errorMessage(warehouses.error)}
            <Button variant="default" onClick={() => void warehouses.refetch()}>
              Load warehouses again
            </Button>
          </Stack>
        </Alert>
      )}
      <Group align="flex-start">
        <Select
          label="Warehouse"
          allowDeselect={false}
          data={[
            { value: ALL, label: 'All warehouses' },
            ...(warehouses.data ?? []).map((w) => ({
              value: w.id,
              label: `${w.code} - ${w.name}`,
            })),
          ]}
          value={warehouseId ?? ALL}
          onChange={(value) => list.setFilters({ warehouseId: value || undefined })}
        />
        <Select
          label="Type"
          allowDeselect={false}
          data={[{ value: ALL, label: 'All types' }, ...TYPE_OPTIONS]}
          value={type ?? ALL}
          onChange={(value) => list.setFilters({ type: (value || undefined) as typeof type })}
        />
        <Select
          label="Status"
          allowDeselect={false}
          data={[
            { value: ALL, label: 'All statuses' },
            { value: 'true', label: 'Active' },
            { value: 'false', label: 'Inactive' },
          ]}
          value={active ?? ALL}
          onChange={(value) => list.setFilters({ active: (value || undefined) as typeof active })}
        />
        <SearchInput
          label="Code starts with"
          value={q}
          onChange={(value) => list.setFilters({ q: value })}
        />
      </Group>
      <DataTable
        label="Locations"
        columns={columns}
        data={locations.data}
        isLoading={locations.isLoading}
        isFetching={locations.isFetching}
        error={locations.error}
        onRetry={() => void locations.refetch()}
        onRowClick={(l) => void navigate(`${LOCATIONS_PATH}/${l.id}`)}
        emptyTitle={filtered ? 'No locations match the filters' : 'No locations yet'}
        emptyAction={
          filtered ? (
            <Button variant="default" onClick={list.resetFilters}>
              Clear filters
            </Button>
          ) : (
            createButton
          )
        }
        {...list.tableProps}
      />
    </Stack>
  );
}
