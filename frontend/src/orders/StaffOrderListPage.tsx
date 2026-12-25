import { Alert, Anchor, Button, Checkbox, Group, Select, Stack, Title } from '@mantine/core';
import { Link, useNavigate } from 'react-router-dom';
import { errorMessage } from '../api/problemMessages';
import { useCurrentUser } from '../auth/useCurrentUser';
import { DataTable, type DataTableColumn } from '../components/DataTable';
import { SearchInput } from '../components/SearchInput';
import { SellerName } from '../inbound/SellerName';
import classes from '../inbound/staff.module.css';
import { multiFilter, singleFilter, useListState } from '../lists/useListState';
import { formatDateTime } from '../products/labels';
import { useWarehouses } from '../warehouses/api';
import { STATUS_LABELS, STATUSES, TYPE_LABELS, TYPE_OPTIONS, TYPES } from './labels';
import { OrderStatusBadge } from './OrderStatusBadge';
import { PICKERS, STAFF_ORDERS_PATH } from './staffAccess';
import { useStaffOrders } from './staffApi';
import { PackShipButtons } from './PackShipButtons';
import type { StaffOrderSummary } from './staffTypes';
import type { OrderStatus, OrderType } from './types';

/** The work lists of the warehouse: what is to do next, by the status of the order. */
const WORK_LISTS: { label: string; title: string; status: OrderStatus[]; step?: boolean }[] = [
  { label: 'To pick', title: 'Orders to pick', status: ['READY_FOR_PICKING', 'PICKING'] },
  { label: 'To pack', title: 'Orders to pack', status: ['PICKED'], step: true },
  { label: 'To ship', title: 'Orders to ship', status: ['PACKED'], step: true },
  { label: 'All orders', title: 'Orders', status: [] },
];

const LIST_OPTIONS = {
  defaultSort: { field: 'createdAt', direction: 'desc' },
  allowedSortFields: ['createdAt'],
  filters: {
    status: multiFilter(STATUSES),
    type: singleFilter(TYPES),
    q: singleFilter(),
    warehouseId: singleFilter(),
    sellerId: singleFilter(),
  },
} as const;

const UUID = /^[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}$/i;
const WAREHOUSE_SORT = ['code,asc'];
// an "all" entry instead of a clear button, which would be too small to touch
const ALL = '';

const sameStatuses = (a: OrderStatus[], b: OrderStatus[]) =>
  a.length === b.length && a.every((status) => b.includes(status));

/** UC-FULFILLMENT-009: the orders of the caller's warehouses (admins: all). */
export function StaffOrderListPage() {
  const navigate = useNavigate();
  const list = useListState(LIST_OPTIONS);
  const { status, type, q } = list.filters;
  // a hand-edited ID in the address would only be answered with an error
  const uuid = (value: string | undefined) => (UUID.test(value ?? '') ? value : undefined);
  const warehouseId = uuid(list.filters.warehouseId);
  const sellerId = uuid(list.filters.sellerId);
  const { page, size, sort } = list.query;
  const warehouses = useWarehouses(WAREHOUSE_SORT);
  const orders = useStaffOrders({
    page,
    size,
    sort,
    status,
    type: type as OrderType | undefined,
    q,
    warehouseId,
    sellerId,
  });
  const filtered = Boolean(status || type || q || warehouseId || sellerId);
  const workList = WORK_LISTS.find((w) => sameStatuses(w.status, status ?? []));
  const roles = useCurrentUser()?.roles ?? [];
  const canWork = PICKERS.some((role) => roles.includes(role));
  const codes = new Map(warehouses.data?.map((w) => [w.id, w.code]));

  // The list shows no recipient name, only the country (UC-FULFILLMENT-009 BR-4).
  const columns: DataTableColumn<StaffOrderSummary>[] = [
    {
      accessor: 'orderNumber',
      noWrap: true,
      title: 'Number',
      render: (o) => (
        <Anchor
          component={Link}
          to={`${STAFF_ORDERS_PATH}/${o.id}`}
          className={classes.rowLink}
          onClick={(e: React.MouseEvent) => e.stopPropagation()}
        >
          {o.orderNumber}
        </Anchor>
      ),
    },
    // the lists to pack and to ship are worked through from here
    ...(workList?.step && canWork
      ? [
          {
            accessor: 'step',
            title: 'Next step',
            render: (o: StaffOrderSummary) => <PackShipButtons order={o} inList />,
          },
        ]
      : []),
    { accessor: 'status', title: 'Status', render: (o) => <OrderStatusBadge status={o.status} /> },
    { accessor: 'type', title: 'Type', render: (o) => TYPE_LABELS[o.type] ?? o.type },
    { accessor: 'sellerId', title: 'Seller', render: (o) => <SellerName sellerId={o.sellerId} /> },
    {
      accessor: 'warehouseId',
      title: 'Warehouse',
      render: (o) => (o.warehouseId ? (codes.get(o.warehouseId) ?? o.warehouseId) : '-'),
    },
    {
      accessor: 'externalOrderReference',
      title: 'External reference',
      render: (o) => o.externalOrderReference ?? '-',
    },
    { accessor: 'lineCount', title: 'Lines' },
    {
      accessor: 'totalQuantity',
      title: 'Units',
      render: (o) => o.totalQuantity.toLocaleString('en-US'),
    },
    { accessor: 'recipient.country', title: 'Country', render: (o) => o.recipient.country },
    {
      accessor: 'createdAt',
      title: 'Created',
      sortable: true,
      render: (o) => formatDateTime(o.createdAt),
    },
  ];

  return (
    <Stack>
      <Title order={2}>{workList?.title ?? 'Orders'}</Title>
      <Group role="group" aria-label="Work lists">
        {WORK_LISTS.map((w) => (
          <Button
            key={w.label}
            variant={w === workList ? 'filled' : 'default'}
            aria-pressed={w === workList}
            onClick={() => list.setFilters({ status: w.status })}
          >
            {w.label}
          </Button>
        ))}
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
        <SearchInput
          label="Search"
          placeholder="Exact number or ref."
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
        <Select
          label="Order type"
          allowDeselect={false}
          data={[{ value: ALL, label: 'All types' }, ...TYPE_OPTIONS]}
          value={type ?? ALL}
          onChange={(value) => list.setFilters({ type: value || undefined })}
        />
        <SearchInput
          label="Seller ID"
          value={sellerId}
          onChange={(value) => list.setFilters({ sellerId: value })}
          validate={(value) => (UUID.test(value) ? undefined : 'Enter a complete seller ID')}
        />
      </Group>
      <Checkbox.Group
        label="Status"
        description="None selected shows all"
        value={status ?? []}
        onChange={(value) => list.setFilters({ status: value as OrderStatus[] })}
      >
        <Group>
          {STATUSES.map((value) => (
            <Checkbox key={value} value={value} label={STATUS_LABELS[value]} />
          ))}
        </Group>
      </Checkbox.Group>
      <DataTable
        label="Orders"
        columns={columns}
        data={orders.data}
        isLoading={orders.isLoading}
        isFetching={orders.isFetching}
        error={orders.error}
        onRetry={() => void orders.refetch()}
        onRowClick={(o) => void navigate(`${STAFF_ORDERS_PATH}/${o.id}`)}
        emptyTitle={filtered ? 'No orders match the filters' : 'No orders'}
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
