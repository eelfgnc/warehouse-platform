import { Alert, Anchor, Button, Group, Select, Stack, Title } from '@mantine/core';
import { Link, useNavigate } from 'react-router-dom';
import { errorMessage } from '../api/problemMessages';
import { DataTable, type DataTableColumn } from '../components/DataTable';
import { SearchInput } from '../components/SearchInput';
import { singleFilter, useListState } from '../lists/useListState';
import { useWarehouses } from '../warehouses/api';
import { useStaffList } from './api';
import { ROLE_LABELS, ROLE_OPTIONS, ROLES, STATUS_OPTIONS, STATUSES } from './labels';
import { StaffStatusBadge, SyncStatusBadge } from './StaffBadges';
import classes from './staff.module.css';
import type { StaffSummary } from './types';

const LIST_OPTIONS = {
  defaultSort: { field: 'createdAt', direction: 'desc' },
  allowedSortFields: ['lastName', 'username', 'createdAt'],
  filters: {
    role: singleFilter(ROLES),
    status: singleFilter(STATUSES),
    warehouseId: singleFilter(),
    q: singleFilter(),
  },
} as const;

const UUID = /^[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}$/i;
const WAREHOUSE_SORT = ['code,asc'];
// an "all" entry instead of a clear button, which would be too small to touch
const ALL = '';

interface StaffListPageProps {
  basePath: string;
  /** Only admins create accounts (UC-WAREHOUSE-010 BR-1). */
  canCreate?: boolean;
}

/** UC-WAREHOUSE-011 */
export function StaffListPage({ basePath, canCreate = false }: StaffListPageProps) {
  const navigate = useNavigate();
  const list = useListState(LIST_OPTIONS);
  const { role, status, q } = list.filters;
  const warehouseId = UUID.test(list.filters.warehouseId ?? '')
    ? list.filters.warehouseId
    : undefined;
  const { page, size, sort } = list.query;
  const warehouses = useWarehouses(WAREHOUSE_SORT);
  const staff = useStaffList({
    page,
    size,
    sort,
    role: role && [role],
    status: status && [status],
    warehouseId,
    q,
  });
  const filtered = Boolean(role || status || warehouseId || q);
  const codes = new Map(warehouses.data?.map((w) => [w.id, w.code]));

  const columns: DataTableColumn<StaffSummary>[] = [
    {
      accessor: 'lastName',
      title: 'Name',
      sortable: true,
      render: (s) => (
        <Anchor
          component={Link}
          to={`${basePath}/${s.id}`}
          className={classes.rowLink}
          onClick={(e: React.MouseEvent) => e.stopPropagation()}
        >
          {s.firstName} {s.lastName}
        </Anchor>
      ),
    },
    { accessor: 'username', title: 'Username', sortable: true },
    { accessor: 'email', title: 'E-mail' },
    { accessor: 'role', title: 'Role', render: (s) => ROLE_LABELS[s.role] },
    {
      accessor: 'warehouseIds',
      title: 'Warehouses',
      render: (s) => s.warehouseIds.map((id) => codes.get(id) ?? '—').join(', '),
    },
    { accessor: 'status', title: 'Status', render: (s) => <StaffStatusBadge status={s.status} /> },
    {
      accessor: 'keycloakSyncStatus',
      title: 'Sync',
      render: (s) => <SyncStatusBadge status={s.keycloakSyncStatus} />,
    },
  ];

  const createButton = canCreate ? (
    <Button component={Link} to={`${basePath}/new`}>
      Create staff member
    </Button>
  ) : undefined;

  return (
    <Stack>
      <Group justify="space-between">
        <Title order={2}>Staff</Title>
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
          label="Role"
          allowDeselect={false}
          data={[{ value: ALL, label: 'All roles' }, ...ROLE_OPTIONS]}
          value={role ?? ALL}
          onChange={(value) => list.setFilters({ role: (value || undefined) as typeof role })}
        />
        <Select
          label="Status"
          allowDeselect={false}
          data={[{ value: ALL, label: 'All statuses' }, ...STATUS_OPTIONS]}
          value={status ?? ALL}
          onChange={(value) => list.setFilters({ status: (value || undefined) as typeof status })}
        />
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
        <SearchInput
          label="Search"
          placeholder="Username, name or e-mail"
          value={q}
          onChange={(value) => list.setFilters({ q: value })}
        />
      </Group>
      <DataTable
        label="Staff members"
        columns={columns}
        data={staff.data}
        isLoading={staff.isLoading}
        isFetching={staff.isFetching}
        error={staff.error}
        onRetry={() => void staff.refetch()}
        onRowClick={(s) => void navigate(`${basePath}/${s.id}`)}
        emptyTitle={filtered ? 'No staff members match the filters' : 'No staff members yet'}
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
