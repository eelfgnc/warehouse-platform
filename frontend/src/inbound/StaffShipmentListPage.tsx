import { Alert, Anchor, Badge, Button, Checkbox, Group, Select, Stack, Title } from '@mantine/core';
import { Link, useNavigate } from 'react-router-dom';
import { errorMessage } from '../api/problemMessages';
import { DataTable, type DataTableColumn } from '../components/DataTable';
import { SearchInput } from '../components/SearchInput';
import { DateRangeFilter } from '../lists/DateRangeFilter';
import { nextDate } from '../lists/dateRange';
import { dateFilter, multiFilter, singleFilter, useListState } from '../lists/useListState';
import { useWarehouses } from '../warehouses/api';
import { STAFF_SHIPMENTS_PATH } from './access';
import { formatDate, STATUS_LABELS, STATUSES } from './labels';
import { SellerName } from './SellerName';
import { ShipmentStatusBadge } from './ShipmentStatusBadge';
import classes from './staff.module.css';
import { useStaffShipments } from './staffApi';
import type { ShipmentStatus, StaffShipmentSummary } from './types';

// Staff never see drafts (UC-INBOUND-007, PO-8).
const STAFF_STATUSES: ShipmentStatus[] = STATUSES.filter((status) => status !== 'DRAFT');

const LIST_OPTIONS = {
  defaultSort: { field: 'expectedArrivalDate', direction: 'asc' },
  allowedSortFields: ['createdAt', 'expectedArrivalDate', 'shipmentNumber'],
  filters: {
    status: multiFilter(STAFF_STATUSES),
    q: singleFilter(),
    warehouseId: singleFilter(),
    sellerId: singleFilter(),
    arrivalFrom: dateFilter(),
    arrivalTo: dateFilter(),
  },
} as const;

const UUID = /^[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}$/i;
const WAREHOUSE_SORT = ['code,asc'];
// an "all" entry instead of a clear button, which would be too small to touch
const ALL = '';

/** UC-INBOUND-007: the shipments of the caller's warehouses, by expected arrival. */
export function StaffShipmentListPage() {
  const navigate = useNavigate();
  const list = useListState(LIST_OPTIONS);
  const { status, q, arrivalFrom, arrivalTo } = list.filters;
  // a hand-edited ID in the address would only be answered with an error
  const uuid = (value: string | undefined) => (UUID.test(value ?? '') ? value : undefined);
  const warehouseId = uuid(list.filters.warehouseId);
  const sellerId = uuid(list.filters.sellerId);
  const { page, size, sort } = list.query;
  const warehouses = useWarehouses(WAREHOUSE_SORT);
  const shipments = useStaffShipments({
    page,
    size,
    sort,
    status,
    q,
    warehouseId,
    sellerId,
    expectedArrivalFrom: arrivalFrom,
    // the API excludes the end date, the user means to include it
    expectedArrivalTo: arrivalTo && nextDate(arrivalTo),
  });
  const filtered = Boolean(status || q || warehouseId || sellerId || arrivalFrom || arrivalTo);

  const columns: DataTableColumn<StaffShipmentSummary>[] = [
    {
      accessor: 'shipmentNumber',
      title: 'Number',
      sortable: true,
      render: (s) => (
        <Anchor
          component={Link}
          to={`${STAFF_SHIPMENTS_PATH}/${s.id}`}
          className={classes.rowLink}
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
    { accessor: 'sellerId', title: 'Seller', render: (s) => <SellerName sellerId={s.sellerId} /> },
    { accessor: 'warehouseCode', title: 'Warehouse', render: (s) => s.warehouseCode ?? '-' },
    { accessor: 'lineCount', title: 'Lines' },
    {
      accessor: 'totalExpectedQuantity',
      title: 'Expected units',
      render: (s) => s.totalExpectedQuantity.toLocaleString('en-US'),
    },
  ];

  return (
    <Stack>
      <Title order={2}>Inbound shipments</Title>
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
        <SearchInput
          label="Search"
          placeholder="Start of the shipment number"
          value={q}
          onChange={(value) => list.setFilters({ q: value })}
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
          label="Seller ID"
          value={sellerId}
          onChange={(value) => list.setFilters({ sellerId: value })}
          validate={(value) => (UUID.test(value) ? undefined : 'Enter a complete seller ID')}
        />
        <DateRangeFilter
          fromLabel="Expected from"
          toLabel="Expected to"
          value={{ from: arrivalFrom, to: arrivalTo }}
          onChange={({ from, to }) => list.setFilters({ arrivalFrom: from, arrivalTo: to })}
        />
      </Group>
      <Checkbox.Group
        label="Status"
        description="None selected shows all"
        value={status ?? []}
        onChange={(value) => list.setFilters({ status: value as ShipmentStatus[] })}
      >
        <Group>
          {STAFF_STATUSES.map((value) => (
            <Checkbox key={value} value={value} label={STATUS_LABELS[value]} />
          ))}
        </Group>
      </Checkbox.Group>
      <DataTable
        label="Inbound shipments"
        columns={columns}
        data={shipments.data}
        isLoading={shipments.isLoading}
        isFetching={shipments.isFetching}
        error={shipments.error}
        onRetry={() => void shipments.refetch()}
        onRowClick={(s) => void navigate(`${STAFF_SHIPMENTS_PATH}/${s.id}`)}
        emptyTitle={filtered ? 'No shipments match the filters' : 'No inbound shipments'}
        emptyDescription={
          filtered ? undefined : 'Shipments appear here once a seller has submitted them.'
        }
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
