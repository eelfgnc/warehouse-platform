import { Anchor, Button, Checkbox, Group, Stack, Text, Title } from '@mantine/core';
import { Link } from 'react-router-dom';
import { DataTable, type DataTableColumn } from '../components/DataTable';
import { SellerName } from '../inbound/SellerName';
import { singleFilter, useListState } from '../lists/useListState';
import { LOCATIONS_PATH } from '../locations/paths';
import { useCanAdjustStock } from '../stock-adjustments/access';
import { adjustPath } from '../stock-adjustments/paths';
import { moveFromPath } from '../stock-moves/paths';
import { formatDateTime, TRACKING_MODE_LABELS } from '../products/labels';
import { useWarehouses } from '../warehouses/api';
import { useStaffStockItems } from './staffApi';
import { validIds } from './staffFilters';
import { STAFF_UNITS_PATH } from './staffPaths';
import { StaffStockFilters } from './StaffStockFilters';
import type { StaffStockItem } from './staffTypes';
import { Wrap } from './Wrap';

const LIST_OPTIONS = {
  defaultSort: { field: 'createdAt', direction: 'desc' },
  allowedSortFields: ['createdAt', 'lastMovementAt', 'sku'],
  filters: {
    warehouseId: singleFilter(),
    locationId: singleFilter(),
    productId: singleFilter(),
    sellerId: singleFilter(),
    includeEmpty: singleFilter(['true'] as const),
  },
} as const;

const WAREHOUSE_SORT = ['code,asc'];
const count = (value: number) => value.toLocaleString('en-US');

/** UC-INVENTORY-003: stock per product and location in the caller's warehouses (admins: all). */
export function StaffStockListPage() {
  const list = useListState(LIST_OPTIONS);
  const ids = validIds(list.filters);
  const includeEmpty = list.filters.includeEmpty === 'true';
  const { page, size, sort } = list.query;
  const stock = useStaffStockItems({
    page,
    size,
    sort,
    ...ids,
    includeEmpty: includeEmpty || undefined,
  });
  const warehouses = useWarehouses(WAREHOUSE_SORT).data;
  const canAdjust = useCanAdjustStock();
  const codes = new Map(warehouses?.map((w) => [w.id, w.code]));
  const filtered = Object.values(ids).some(Boolean);

  const columns: DataTableColumn<StaffStockItem>[] = [
    {
      accessor: 'sku',
      title: 'SKU',
      sortable: true,
      render: (s) => (
        <Wrap miw={110} maw={200}>
          <Anchor component={Link} to={`/warehouse/products/${s.productId}`} inherit>
            {s.sku ?? 'Not known yet'}
          </Anchor>
        </Wrap>
      ),
    },
    {
      accessor: 'locationCode',
      title: 'Location',
      noWrap: true,
      render: (s) => (
        <Anchor component={Link} to={`${LOCATIONS_PATH}/${s.locationId}`} inherit>
          {s.locationCode ?? 'Not known yet'}
        </Anchor>
      ),
    },
    { accessor: 'onHand', title: 'On hand', textAlign: 'right', render: (s) => count(s.onHand) },
    {
      accessor: 'reserved',
      title: 'Reserved',
      textAlign: 'right',
      render: (s) => count(s.reserved),
    },
    {
      accessor: 'available',
      title: 'Available',
      textAlign: 'right',
      render: (s) => (
        <Text span fw={700} inherit>
          {count(s.available)}
        </Text>
      ),
    },
    {
      accessor: 'move',
      title: 'Move',
      render: (s) =>
        s.available > 0 ? (
          <Anchor
            component={Link}
            to={moveFromPath(s.productId, s.locationId)}
            aria-label={`Move ${s.sku ?? 'this product'} from ${s.locationCode ?? 'this location'}`}
          >
            Move
          </Anchor>
        ) : (
          '-'
        ),
    },
    ...(canAdjust
      ? [
          {
            accessor: 'adjust',
            title: 'Adjust',
            render: (s: StaffStockItem) => (
              <Anchor
                component={Link}
                to={adjustPath(s.productId, s.locationId)}
                aria-label={`Adjust ${s.sku ?? 'this product'} at ${s.locationCode ?? 'this location'}`}
              >
                Adjust
              </Anchor>
            ),
          },
        ]
      : []),
    {
      accessor: 'warehouseId',
      title: 'Warehouse',
      render: (s) => codes.get(s.warehouseId) ?? s.warehouseId,
    },
    {
      accessor: 'units',
      title: 'Units',
      noWrap: true,
      render: (s) =>
        s.trackingMode === 'SERIALIZED' ? (
          <Anchor
            component={Link}
            to={`${STAFF_UNITS_PATH}?productId=${s.productId}&locationId=${s.locationId}`}
            aria-label={`View units of ${s.sku ?? 'this product'} at ${s.locationCode ?? 'this location'}`}
          >
            View units
          </Anchor>
        ) : (
          '-'
        ),
    },
    {
      accessor: 'trackingMode',
      title: 'Tracking',
      render: (s) => TRACKING_MODE_LABELS[s.trackingMode] ?? s.trackingMode,
    },
    {
      accessor: 'sellerId',
      title: 'Seller',
      render: (s) => (
        <Wrap miw={110} maw={200}>
          <SellerName sellerId={s.sellerId} />
        </Wrap>
      ),
    },
    {
      accessor: 'lastMovementAt',
      title: 'Last movement',
      sortable: true,
      render: (s) => (s.lastMovementAt ? formatDateTime(s.lastMovementAt) : '-'),
    },
  ];

  const clear = filtered ? (
    <Button
      variant="default"
      onClick={() =>
        list.setFilters({
          warehouseId: undefined,
          locationId: undefined,
          productId: undefined,
          sellerId: undefined,
        })
      }
    >
      Clear filters
    </Button>
  ) : null;

  return (
    <Stack>
      <Group justify="space-between">
        <Title order={2}>Stock</Title>
        <Button component={Link} to={STAFF_UNITS_PATH}>
          Find a unit
        </Button>
      </Group>
      <Group align="flex-start">
        <StaffStockFilters values={ids} onChange={list.setFilters} />
      </Group>
      <Checkbox
        label="Show empty stock items"
        checked={includeEmpty}
        onChange={(e) =>
          list.setFilters({ includeEmpty: e.currentTarget.checked ? 'true' : undefined })
        }
      />
      <DataTable
        label="Stock items"
        idAccessor="stockItemId"
        columns={columns}
        data={stock.data}
        isLoading={stock.isLoading}
        isFetching={stock.isFetching}
        error={stock.error}
        onRetry={() => void stock.refetch()}
        emptyTitle={filtered ? 'No stock matches the filters' : 'No stock'}
        emptyDescription={
          includeEmpty
            ? 'Quarantined goods are not part of stock.'
            : 'Empty stock items are hidden. Quarantined goods are not part of stock.'
        }
        emptyAction={
          <Group justify="center">
            {!includeEmpty && (
              <Button variant="default" onClick={() => list.setFilters({ includeEmpty: 'true' })}>
                Include empty ones
              </Button>
            )}
            {clear}
          </Group>
        }
        {...list.tableProps}
      />
    </Stack>
  );
}
