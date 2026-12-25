import { Alert, Anchor, Button, Group, Select, Stack, Title } from '@mantine/core';
import { Link } from 'react-router-dom';
import { errorMessage } from '../api/problemMessages';
import { DataTable, type DataTableColumn } from '../components/DataTable';
import { DateRangeFilter } from '../lists/DateRangeFilter';
import { dateFilter, singleFilter, useListState } from '../lists/useListState';
import { useStaffNames } from '../orders/staffNames';
import { formatDateTime } from '../products/labels';
import { validIds } from '../stock/staffFilters';
import { LocationFilter, ProductFilter } from '../stock/StaffStockFilters';
import { Wrap } from '../stock/Wrap';
import { useWarehouses } from '../warehouses/api';
import { useStockMoves } from './api';
import { count } from './moveValues';
import { MOVES_PATH, NEW_MOVE_PATH } from './paths';
import type { StockMove } from './types';

const LIST_OPTIONS = {
  defaultSort: { field: 'createdAt', direction: 'desc' },
  allowedSortFields: ['createdAt'],
  filters: {
    warehouseId: singleFilter(),
    locationId: singleFilter(),
    productId: singleFilter(),
    createdFrom: dateFilter('start'),
    createdTo: dateFilter('end-exclusive'),
  },
} as const;

const WAREHOUSE_SORT = ['code,asc'];
const ALL = '';

/** UC-INVENTORY-021, the history of moves in the caller's warehouses (admins: all). */
export function MoveListPage() {
  const list = useListState(LIST_OPTIONS);
  const ids = validIds(list.filters);
  const { page, size, sort, createdFrom, createdTo } = list.query;
  const { warehouseId, locationId, productId } = ids;
  const moves = useStockMoves({
    page,
    size,
    sort,
    warehouseId,
    locationId,
    productId,
    createdFrom,
    createdTo,
  });
  const warehouses = useWarehouses(WAREHOUSE_SORT);
  const nameOf = useStaffNames((moves.data?.content ?? []).map((m) => m.movedByUserId));
  const filtered = Boolean(
    warehouseId || locationId || productId || list.filters.createdFrom || list.filters.createdTo,
  );

  const columns: DataTableColumn<StockMove>[] = [
    {
      accessor: 'createdAt',
      title: 'Moved',
      sortable: true,
      render: (m) => (
        <Anchor
          component={Link}
          to={`${MOVES_PATH}/${m.moveId}`}
          aria-label={`View move of ${m.sku} on ${formatDateTime(m.movedAt)}`}
          inherit
        >
          {formatDateTime(m.movedAt)}
        </Anchor>
      ),
    },
    {
      accessor: 'sku',
      title: 'SKU',
      render: (m) => (
        <Wrap miw={110} maw={220}>
          {m.sku}
        </Wrap>
      ),
    },
    {
      accessor: 'fromLocationCode',
      title: 'From',
      noWrap: true,
      render: (m) => m.fromLocationCode ?? '-',
    },
    {
      accessor: 'toLocationCode',
      title: 'To',
      noWrap: true,
      render: (m) => m.toLocationCode ?? '-',
    },
    {
      accessor: 'quantity',
      title: 'Quantity',
      textAlign: 'right',
      render: (m) => count(m.quantity),
    },
    {
      accessor: 'warehouseId',
      title: 'Warehouse',
      render: (m) => warehouses.data?.find((w) => w.id === m.warehouseId)?.code ?? m.warehouseId,
    },
    { accessor: 'movedByUserId', title: 'Moved by', render: (m) => nameOf(m.movedByUserId) },
  ];

  const clear = () =>
    list.setFilters({
      warehouseId: undefined,
      locationId: undefined,
      productId: undefined,
      createdFrom: undefined,
      createdTo: undefined,
    });

  return (
    <Stack>
      <Group justify="space-between">
        <Title order={2}>Stock moves</Title>
        <Button component={Link} to={NEW_MOVE_PATH}>
          Move stock
        </Button>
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
          // a location belongs to one warehouse
          onChange={(value) =>
            list.setFilters({ warehouseId: value || undefined, locationId: undefined })
          }
        />
        <LocationFilter values={ids} onChange={list.setFilters} />
        <ProductFilter values={ids} onChange={list.setFilters} />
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
        label="Stock moves"
        idAccessor="moveId"
        columns={columns}
        data={moves.data}
        isLoading={moves.isLoading}
        isFetching={moves.isFetching}
        error={moves.error}
        onRetry={() => void moves.refetch()}
        emptyTitle={filtered ? 'No move matches the filters' : 'No stock has been moved yet'}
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
