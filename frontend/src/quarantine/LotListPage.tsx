import { Alert, Anchor, Button, Group, Select, Stack, Text, Title } from '@mantine/core';
import { Link, useLocation, useNavigate } from 'react-router-dom';
import { errorMessage } from '../api/problemMessages';
import { DataTable, type DataTableColumn } from '../components/DataTable';
import classes from '../inbound/staff.module.css';
import { singleFilter, useListState } from '../lists/useListState';
import { formatDateTime } from '../products/labels';
import { Wrap } from '../stock/Wrap';
import { useWarehouses } from '../warehouses/api';
import { useDefaultLotStatus } from './access';
import { useLots } from './api';
import { LOT_STATUS_LABELS, LOT_STATUSES } from './labels';
import { LotStatusBadge } from './LotStatusBadge';
import { QUARANTINE_PATH } from './paths';
import { SellerCompany } from './SellerCompany';
import type { Lot, LotStatus } from './types';

const LIST_OPTIONS = {
  defaultSort: { field: 'createdAt', direction: 'desc' },
  allowedSortFields: ['createdAt'],
  filters: {
    status: singleFilter<LotStatus | 'ALL'>([...LOT_STATUSES, 'ALL']),
    warehouseId: singleFilter(),
    sellerId: singleFilter(),
  },
} as const;

const UUID = /^[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}$/i;
const WAREHOUSE_SORT = ['code,asc'];
// an "all" entry instead of a clear button, which would be too small to touch
const ALL_WAREHOUSES = '';

/** UC-INVENTORY-005: the quarantine lots of the caller's warehouses. */
export function LotListPage() {
  const navigate = useNavigate();
  const listSearch = useLocation().search;
  const list = useListState(LIST_OPTIONS);
  const defaultStatus = useDefaultLotStatus();
  const status = list.filters.status ?? defaultStatus;
  // a hand-edited ID in the address would only be answered with an error
  const uuid = (value: string | undefined) => (UUID.test(value ?? '') ? value : undefined);
  const warehouseId = uuid(list.filters.warehouseId);
  const sellerId = uuid(list.filters.sellerId);
  const { page, size, sort } = list.query;
  const warehouses = useWarehouses(WAREHOUSE_SORT);
  const lots = useLots({
    page,
    size,
    sort,
    status: status === 'ALL' ? undefined : [status],
    warehouseId,
    sellerId,
  });
  const codes = new Map(warehouses.data?.map((w) => [w.id, w.code]));
  const filtered = Boolean(warehouseId || sellerId || list.filters.status);

  const columns: DataTableColumn<Lot>[] = [
    {
      accessor: 'lotNumber',
      title: 'Lot',
      render: (lot) => (
        <Anchor
          component={Link}
          to={`${QUARANTINE_PATH}/${lot.lotId}`}
          state={{ listSearch }}
          className={classes.rowLink}
          style={{ whiteSpace: 'nowrap' }}
          onClick={(e: React.MouseEvent) => e.stopPropagation()}
        >
          {lot.lotNumber}
        </Anchor>
      ),
    },
    {
      accessor: 'status',
      title: 'Status',
      render: (lot) => <LotStatusBadge status={lot.status} />,
    },
    { accessor: 'sku', title: 'SKU', render: (lot) => <Wrap miw={96}>{lot.sku}</Wrap> },
    {
      accessor: 'quantity',
      title: 'Units',
      render: (lot) => lot.quantity.toLocaleString('en-US'),
    },
    {
      accessor: 'locationCode',
      title: 'Location',
      render: (lot) => {
        const warehouse = codes.get(lot.warehouseId);
        return (
          <Wrap miw={96}>
            {warehouse ? `${warehouse} / ` : ''}
            {lot.locationCode ?? 'Not known yet'}
          </Wrap>
        );
      },
    },
    {
      accessor: 'sellerId',
      title: 'Seller',
      render: (lot) => (
        <Wrap miw={96}>
          <SellerCompany sellerId={lot.sellerId} />
        </Wrap>
      ),
    },
    {
      accessor: 'createdAt',
      title: 'Created',
      sortable: true,
      render: (lot) => formatDateTime(lot.createdAt),
    },
  ];

  return (
    <Stack>
      <Title order={2}>Quarantine</Title>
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
      <Group align="flex-end">
        <Select
          label="Status"
          allowDeselect={false}
          data={[
            { value: 'ALL', label: 'All statuses' },
            ...LOT_STATUSES.map((value) => ({ value, label: LOT_STATUS_LABELS[value] })),
          ]}
          value={status}
          onChange={(value) => list.setFilters({ status: value as LotStatus | 'ALL' })}
        />
        <Select
          label="Warehouse"
          allowDeselect={false}
          data={[
            { value: ALL_WAREHOUSES, label: 'All warehouses' },
            ...(warehouses.data ?? []).map((w) => ({
              value: w.id,
              label: `${w.code} - ${w.name}`,
            })),
          ]}
          value={warehouseId ?? ALL_WAREHOUSES}
          onChange={(value) => list.setFilters({ warehouseId: value || undefined })}
        />
        {sellerId && (
          <Group gap="xs">
            <Text>
              Seller: <SellerCompany sellerId={sellerId} />
            </Text>
            <Button variant="default" onClick={() => list.setFilters({ sellerId: undefined })}>
              Show all sellers
            </Button>
          </Group>
        )}
      </Group>
      <DataTable
        label="Quarantine lots"
        idAccessor="lotId"
        columns={columns}
        data={lots.data}
        isLoading={lots.isLoading}
        isFetching={lots.isFetching}
        error={lots.error}
        onRetry={() => void lots.refetch()}
        onRowClick={(lot) =>
          void navigate(`${QUARANTINE_PATH}/${lot.lotId}`, { state: { listSearch } })
        }
        emptyTitle={
          status === 'ALL'
            ? 'No quarantine lots'
            : `No lots with the status "${LOT_STATUS_LABELS[status]}"`
        }
        emptyAction={
          <Group>
            {status !== 'ALL' && (
              <Button variant="default" onClick={() => list.setFilters({ status: 'ALL' })}>
                Show all statuses
              </Button>
            )}
            {filtered && (
              <Button variant="default" onClick={list.resetFilters}>
                Clear filters
              </Button>
            )}
          </Group>
        }
        {...list.tableProps}
      />
    </Stack>
  );
}
