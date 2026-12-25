import { Anchor, Button, Checkbox, Group, Stack, Text, Title } from '@mantine/core';
import { Link, useLocation, useNavigate } from 'react-router-dom';
import { DataTable, type DataTableColumn } from '../components/DataTable';
import classes from '../inbound/staff.module.css';
import { SellerName } from '../inbound/SellerName';
import { multiFilter, singleFilter, useListState } from '../lists/useListState';
import { formatDateTime } from '../products/labels';
import { useWarehouses } from '../warehouses/api';
import { STATUSES } from './labels';
import { ScanField } from './ScanField';
import { useStaffUnits } from './staffApi';
import { validIds } from './staffFilters';
import { STAFF_STATUS_LABELS, STAFF_STATUS_OPTIONS } from './staffLabels';
import { STAFF_STOCK_PATH, STAFF_UNITS_PATH } from './staffPaths';
import { StaffStockFilters } from './StaffStockFilters';
import type { StaffUnit } from './staffTypes';
import type { UnitStatus } from './types';
import { UnitStatusBadge } from './UnitStatusBadge';
import { Wrap } from './Wrap';

const LIST_OPTIONS = {
  defaultSort: { field: 'createdAt', direction: 'desc' },
  allowedSortFields: ['createdAt', 'updatedAt', 'barcode'],
  filters: {
    barcode: singleFilter(),
    status: multiFilter(STATUSES),
    warehouseId: singleFilter(),
    locationId: singleFilter(),
    productId: singleFilter(),
    sellerId: singleFilter(),
  },
} as const;

const WAREHOUSE_SORT = ['code,asc'];
const NO_OTHER_FILTERS = {
  status: undefined,
  warehouseId: undefined,
  locationId: undefined,
  productId: undefined,
  sellerId: undefined,
};

/** UC-INVENTORY-003: serialized units in the caller's warehouses (admins: all), found by barcode. */
export function StaffUnitListPage() {
  const navigate = useNavigate();
  const { search } = useLocation();
  const list = useListState(LIST_OPTIONS);
  const { barcode, status } = list.filters;
  const ids = validIds(list.filters);
  const units = useStaffUnits({ ...list.query, ...validIds(list.query) });
  const warehouses = useWarehouses(WAREHOUSE_SORT).data;
  const codes = new Map(warehouses?.map((w) => [w.id, w.code]));
  const narrowed = Boolean(status || Object.values(ids).some(Boolean));
  // lets the detail page lead back to the same filters and page
  const state = { listSearch: search };

  // A scan asks where this one unit is: filters of an earlier search must not hide it.
  const scan = (code: string | undefined) => {
    if (!code) {
      list.setFilters({ barcode: undefined });
    } else if (code === barcode && !narrowed && list.page === 0) {
      void units.refetch();
    } else {
      list.setFilters({ barcode: code, ...NO_OTHER_FILTERS });
    }
  };

  const columns: DataTableColumn<StaffUnit>[] = [
    {
      accessor: 'barcode',
      title: 'Barcode',
      sortable: true,
      noWrap: true,
      render: (u) => (
        <Anchor
          component={Link}
          to={`${STAFF_UNITS_PATH}/${u.unitId}`}
          state={state}
          className={classes.rowLink}
          onClick={(e: React.MouseEvent) => e.stopPropagation()}
        >
          {u.barcode}
        </Anchor>
      ),
    },
    {
      accessor: 'locationCode',
      title: 'Location',
      noWrap: true,
      render: (u) => (
        <Text span fw={700} inherit>
          {u.locationId ? (u.locationCode ?? 'Not known yet') : 'No location'}
        </Text>
      ),
    },
    {
      accessor: 'status',
      title: 'Status',
      render: (u) => <UnitStatusBadge status={u.status} labels={STAFF_STATUS_LABELS} />,
    },
    {
      accessor: 'warehouseId',
      title: 'Warehouse',
      render: (u) => codes.get(u.warehouseId) ?? u.warehouseId,
    },
    {
      accessor: 'sku',
      title: 'SKU',
      render: (u) => (
        <Wrap miw={110} maw={220}>
          {u.sku ?? 'Not known yet'}
        </Wrap>
      ),
    },
    {
      accessor: 'manufacturerSerial',
      title: 'Manufacturer serial',
      render: (u) => (
        <Wrap miw={110} maw={220}>
          {u.manufacturerSerial ?? '-'}
        </Wrap>
      ),
    },
    {
      accessor: 'sellerId',
      title: 'Seller',
      render: (u) => (
        <Wrap miw={110} maw={200}>
          <SellerName sellerId={u.sellerId} />
        </Wrap>
      ),
    },
    {
      accessor: 'updatedAt',
      title: 'Last changed',
      sortable: true,
      render: (u) => formatDateTime(u.updatedAt),
    },
  ];

  const onlyBarcode = Boolean(barcode) && !narrowed;

  return (
    <Stack>
      <Group justify="space-between">
        <Title order={2}>Serialized units</Title>
        <Button component={Link} to={STAFF_STOCK_PATH} variant="default">
          Back to stock
        </Button>
      </Group>
      <ScanField value={barcode} onScan={scan} />
      {onlyBarcode ? (
        // the answer to a scan stands right below the field, also on a small screen
        <Group>
          <Button variant="default" onClick={list.resetFilters}>
            Show all units and filters
          </Button>
        </Group>
      ) : (
        <>
          <Group align="flex-start">
            <StaffStockFilters values={ids} onChange={list.setFilters} />
          </Group>
          <Checkbox.Group
            label="Status"
            description="None selected shows all"
            value={status ?? []}
            onChange={(value) => list.setFilters({ status: value as UnitStatus[] })}
          >
            <Group>
              {STAFF_STATUS_OPTIONS.map(({ value, label }) => (
                <Checkbox key={value} value={value} label={label} />
              ))}
            </Group>
          </Checkbox.Group>
        </>
      )}
      <DataTable
        label="Serialized units"
        idAccessor="unitId"
        columns={columns}
        data={units.data}
        isLoading={units.isLoading}
        isFetching={units.isFetching}
        error={units.error}
        onRetry={() => void units.refetch()}
        onRowClick={(u) => void navigate(`${STAFF_UNITS_PATH}/${u.unitId}`, { state })}
        emptyTitle={
          onlyBarcode
            ? `No unit with barcode ${barcode}`
            : narrowed || barcode
              ? 'No units match the filters'
              : 'No serialized units'
        }
        emptyDescription={
          onlyBarcode
            ? 'There is none in your warehouses. Only a whole barcode is found.'
            : undefined
        }
        emptyAction={
          narrowed ? (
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
