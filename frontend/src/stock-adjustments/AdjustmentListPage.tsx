import { Alert, Anchor, Button, Group, Select, Stack, Title } from '@mantine/core';
import { Link } from 'react-router-dom';
import { errorMessage } from '../api/problemMessages';
import { DataTable, type DataTableColumn } from '../components/DataTable';
import { SearchInput } from '../components/SearchInput';
import { REJECTION_REASON_LABELS } from '../inbound/labels';
import { SellerName } from '../inbound/SellerName';
import { DateRangeFilter } from '../lists/DateRangeFilter';
import { dateFilter, singleFilter, useListState } from '../lists/useListState';
import { useStaffNames } from '../orders/staffNames';
import { formatDateTime } from '../products/labels';
import { isUuid, validIds } from '../stock/staffFilters';
import { ProductFilter } from '../stock/StaffStockFilters';
import { Wrap } from '../stock/Wrap';
import { useWarehouses } from '../warehouses/api';
import { useCanAdjustStock } from './access';
import { useAdjustments } from './api';
import { Change } from './Change';
import { REASON_LABELS, REASONS } from './labels';
import { ADJUSTMENTS_PATH, NEW_ADJUSTMENT_PATH } from './paths';
import type { Adjustment } from './types';

const LIST_OPTIONS = {
  defaultSort: { field: 'createdAt', direction: 'desc' },
  allowedSortFields: ['createdAt'],
  filters: {
    warehouseId: singleFilter(),
    productId: singleFilter(),
    sellerId: singleFilter(),
    reason: singleFilter(['COUNT_CORRECTION', 'LOST', 'FOUND', 'DAMAGED'] as const),
    createdFrom: dateFilter('start'),
    createdTo: dateFilter('end-exclusive'),
  },
} as const;

const WAREHOUSE_SORT = ['code,asc'];
const ALL = '';

/** UC-INVENTORY-010, the adjustments of the caller's warehouses (admins: all). */
export function AdjustmentListPage() {
  const list = useListState(LIST_OPTIONS);
  const canAdjust = useCanAdjustStock();
  const { warehouseId, productId, sellerId } = validIds(list.filters);
  const { reason } = list.filters;
  const { page, size, sort, createdFrom, createdTo } = list.query;
  const adjustments = useAdjustments({
    page,
    size,
    sort,
    warehouseId,
    productId,
    sellerId,
    reason,
    createdFrom,
    createdTo,
  });
  const warehouses = useWarehouses(WAREHOUSE_SORT);
  const nameOf = useStaffNames((adjustments.data?.content ?? []).map((a) => a.adjustedByUserId));
  const filtered = Boolean(
    warehouseId ||
    productId ||
    sellerId ||
    reason ||
    list.filters.createdFrom ||
    list.filters.createdTo,
  );

  const columns: DataTableColumn<Adjustment>[] = [
    {
      accessor: 'createdAt',
      title: 'Adjusted',
      sortable: true,
      render: (a) => (
        <Anchor
          component={Link}
          to={`${ADJUSTMENTS_PATH}/${a.adjustmentId}`}
          aria-label={`View adjustment of ${a.sku} on ${formatDateTime(a.adjustedAt)}`}
          inherit
        >
          {formatDateTime(a.adjustedAt)}
        </Anchor>
      ),
    },
    {
      accessor: 'sku',
      title: 'SKU',
      render: (a) => (
        <Wrap miw={110} maw={220}>
          {a.sku}
        </Wrap>
      ),
    },
    {
      accessor: 'quantityDelta',
      title: 'Change',
      render: (a) => <Change delta={a.quantityDelta} />,
    },
    {
      accessor: 'reasonCode',
      title: 'Reason',
      render: (a) =>
        a.damageReasonCode
          ? `${REASON_LABELS[a.reasonCode]} (${REJECTION_REASON_LABELS[a.damageReasonCode]})`
          : REASON_LABELS[a.reasonCode],
    },
    {
      accessor: 'locationCode',
      title: 'Location',
      noWrap: true,
      render: (a) => a.locationCode ?? '-',
    },
    {
      accessor: 'warehouseId',
      title: 'Warehouse',
      render: (a) => warehouses.data?.find((w) => w.id === a.warehouseId)?.code ?? a.warehouseId,
    },
    {
      accessor: 'sellerId',
      title: 'Seller',
      render: (a) => (
        <Wrap miw={110} maw={200}>
          <SellerName sellerId={a.sellerId} />
        </Wrap>
      ),
    },
    { accessor: 'adjustedByUserId', title: 'By', render: (a) => nameOf(a.adjustedByUserId) },
  ];

  const clear = () =>
    list.setFilters({
      warehouseId: undefined,
      productId: undefined,
      sellerId: undefined,
      reason: undefined,
      createdFrom: undefined,
      createdTo: undefined,
    });

  return (
    <Stack>
      <Group justify="space-between">
        <Title order={2}>Stock adjustments</Title>
        {canAdjust && (
          <Button component={Link} to={NEW_ADJUSTMENT_PATH}>
            Adjust stock
          </Button>
        )}
      </Group>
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
          label="Reason"
          allowDeselect={false}
          data={[
            { value: ALL, label: 'All reasons' },
            ...REASONS.map((r) => ({ value: r, label: REASON_LABELS[r] })),
          ]}
          value={reason ?? ALL}
          onChange={(value) => list.setFilters({ reason: REASONS.find((r) => r === value) })}
        />
        <ProductFilter values={{ productId }} onChange={list.setFilters} />
        <SearchInput
          label="Seller ID"
          value={sellerId}
          onChange={(value) => list.setFilters({ sellerId: value })}
          validate={(value) => (isUuid(value) ? undefined : 'Enter a complete seller ID')}
        />
        <DateRangeFilter
          value={{ from: list.filters.createdFrom, to: list.filters.createdTo }}
          onChange={(range) => list.setFilters({ createdFrom: range.from, createdTo: range.to })}
        />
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
      <DataTable
        label="Stock adjustments"
        idAccessor="adjustmentId"
        columns={columns}
        data={adjustments.data}
        isLoading={adjustments.isLoading}
        isFetching={adjustments.isFetching}
        error={adjustments.error}
        onRetry={() => void adjustments.refetch()}
        emptyTitle={filtered ? 'No adjustment matches the filters' : 'No stock adjustment yet'}
        emptyAction={
          filtered ? (
            <Button variant="default" onClick={clear}>
              Clear filters
            </Button>
          ) : undefined
        }
        {...list.tableProps}
      />
    </Stack>
  );
}
