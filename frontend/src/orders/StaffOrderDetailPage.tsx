import { Alert, Anchor, Button, Group, Stack, Table, Title } from '@mantine/core';
import type { ReactNode } from 'react';
import { Link, useParams } from 'react-router-dom';
import { formatAddress } from '../address/address';
import { errorMessage } from '../api/problemMessages';
import { ErrorState } from '../components/ErrorState';
import { LoadingState } from '../components/LoadingState';
import { SellerName } from '../inbound/SellerName';
import classes from '../inbound/staff.module.css';
import { formatDateTime } from '../products/labels';
import { STAFF_SELLERS_PATH } from '../sellers/paths';
import { useWarehouses } from '../warehouses/api';
import { holdReasonLabel, shortageReasonLabel, STATUS_LABELS, TYPE_LABELS } from './labels';
import { OrderStatusBadge } from './OrderStatusBadge';
import { PackShipButtons } from './PackShipButtons';
import { PickOrderButton } from './PickOrderButton';
import { STAFF_ORDERS_PATH } from './staffAccess';
import { useStaffOrder } from './staffApi';
import { StaffCancelOrderAction } from './StaffCancelOrderAction';
import { StaffCorrectTrackingAction } from './StaffCorrectTrackingAction';
import { staffCancelledByLabel, staffCancelReasonLabel } from './staffLabels';
import { useStaffNames } from './staffNames';
import { StaffPickList } from './StaffPickList';
import type { Parcel, StaffOrder } from './staffTypes';

type Row = [string, ReactNode];

const present = (rows: [string, ReactNode][]): Row[] => rows.filter((row) => Boolean(row[1]));

function Details({ label, rows }: { label: string; rows: Row[] }) {
  return (
    <Table variant="vertical" withTableBorder aria-label={label}>
      <Table.Tbody>
        {rows.map(([name, value]) => (
          <Table.Tr key={name}>
            <Table.Th w={220}>{name}</Table.Th>
            {/* carrier and tracking number are free text: a long one must not widen the page */}
            <Table.Td style={{ overflowWrap: 'anywhere' }}>{value}</Table.Td>
          </Table.Tr>
        ))}
      </Table.Tbody>
    </Table>
  );
}

type Name = (userId: string) => string;

/** A step with its time and, if known, who did it. */
function step(at: string | undefined, userId: string | undefined, name: Name): string | undefined {
  if (!at) return undefined;
  return userId ? `${formatDateTime(at)} by ${name(userId)}` : formatDateTime(at);
}

function orderRows(order: StaffOrder, warehouse: string | undefined, name: Name): Row[] {
  return present([
    [
      'Seller',
      <Anchor
        component={Link}
        to={`${STAFF_SELLERS_PATH}/${order.sellerId}`}
        className={classes.rowLink}
      >
        <SellerName sellerId={order.sellerId} />
      </Anchor>,
    ],
    ['Warehouse', warehouse ?? 'Not assigned yet'],
    ['Type', TYPE_LABELS[order.type] ?? order.type],
    ['External reference', order.externalOrderReference],
    ['Sales channel', order.salesChannel],
    ['Carrier', order.carrier],
    ['Tracking number', order.trackingNumber],
    ['Quarantine lot', order.quarantineLotId],
    ['Created', step(order.createdAt, undefined, name)],
    ['Last updated', step(order.updatedAt, undefined, name)],
    ['Ready for picking', step(order.readyForPickingAt, undefined, name)],
    ['Picking started', step(order.pickingStartedAt, order.pickingStartedBy, name)],
    ['Picked', step(order.pickedAt, order.pickedBy, name)],
    ['Packed', step(order.packedAt, order.packedBy, name)],
    ['Shipped', step(order.shippedAt, order.shippedBy, name)],
  ]);
}

function cancellationRows(order: StaffOrder, name: Name): Row[] {
  const { cancelledByRole: role, cancelledBy, cancellationReasonCode: code } = order;
  // a seller is not a staff member: there is no name to look up
  const person = role !== 'SELLER' && cancelledBy ? name(cancelledBy) : undefined;
  const by = [role && staffCancelledByLabel(role), person].filter(Boolean).join(', ');
  return present([
    ['Cancelled', order.cancelledAt && formatDateTime(order.cancelledAt)],
    ['Cancelled by', by],
    ['Status before', order.cancelledFromStatus && STATUS_LABELS[order.cancelledFromStatus]],
    ['Reason', code && staffCancelReasonLabel(code)],
    ['Staff note', order.cancellationNote],
    ["Seller's cancellation note", order.cancellationReason],
  ]);
}

function recipientRows({ recipient }: StaffOrder): Row[] {
  return present([
    ['Name', recipient.name],
    ['Phone', recipient.phone],
    ['E-mail', recipient.email],
    ['Address', formatAddress(recipient.address)],
  ]);
}

function parcelRows(parcel: Parcel): Row[] {
  const n = (value: number) => value.toLocaleString('en-US');
  return present([
    ['Weight', `${n(parcel.weightGrams)} g`],
    ['Dimensions', `${n(parcel.lengthMm)} x ${n(parcel.widthMm)} x ${n(parcel.heightMm)} mm`],
    ['Packing photos', n(parcel.attachmentIds.length)],
  ]);
}

/** Why an order waits for stock; only admins see such orders (UC-FULFILLMENT-009 A1). */
function Hold({ order }: { order: StaffOrder }) {
  return (
    <Alert color="orange" title="This order is on hold">
      <Stack gap="xs">
        {order.holdReason && <span>{holdReasonLabel(order.holdReason)}</span>}
        {order.holdShortages?.map((s) => (
          <span key={s.productId}>
            {`${s.sku}: ${shortageReasonLabel(s.reason)} (requested ${s.requested.toLocaleString('en-US')}, available in total ${s.availableTotal.toLocaleString('en-US')})`}
          </span>
        ))}
      </Stack>
    </Alert>
  );
}

function Lines({ order }: { order: StaffOrder }) {
  return (
    <Table.ScrollContainer minWidth={480}>
      <Table aria-label="Products" withTableBorder>
        <Table.Thead>
          <Table.Tr>
            <Table.Th>SKU</Table.Th>
            <Table.Th>Product</Table.Th>
            <Table.Th>Quantity</Table.Th>
          </Table.Tr>
        </Table.Thead>
        <Table.Tbody>
          {order.lines.map((line) => (
            <Table.Tr key={line.lineId}>
              <Table.Td>{line.sku}</Table.Td>
              <Table.Td>{line.productName}</Table.Td>
              <Table.Td>{line.quantity.toLocaleString('en-US')}</Table.Td>
            </Table.Tr>
          ))}
        </Table.Tbody>
      </Table>
    </Table.ScrollContainer>
  );
}

function Order({ order, refresh }: { order: StaffOrder; refresh: ReactNode }) {
  const warehouses = useWarehouses(undefined);
  const found = warehouses.data?.find((w) => w.id === order.warehouseId);
  const warehouse = found ? `${found.code} - ${found.name}` : order.warehouseId;
  const name = useStaffNames(
    [
      order.pickingStartedBy,
      order.pickedBy,
      order.packedBy,
      order.shippedBy,
      order.cancelledByRole === 'SELLER' ? undefined : order.cancelledBy,
    ].filter((id): id is string => Boolean(id)),
  );
  const cancelled = cancellationRows(order, name);

  return (
    <Stack>
      <Group justify="space-between">
        <Group>
          <Title order={2}>{order.orderNumber}</Title>
          <OrderStatusBadge status={order.status} />
        </Group>
        <Group>
          {refresh}
          <PickOrderButton order={order} />
          <PackShipButtons order={order} />
          <StaffCancelOrderAction order={order} />
          <StaffCorrectTrackingAction order={order} />
        </Group>
      </Group>
      {order.status === 'ON_HOLD' && <Hold order={order} />}
      {cancelled.length > 0 && (
        <>
          <Title order={3}>Cancellation</Title>
          <Details label="Cancellation" rows={cancelled} />
        </>
      )}
      <Title order={3}>Pick list</Title>
      <StaffPickList order={order} />
      <Title order={3}>Products</Title>
      <Lines order={order} />
      <Title order={3}>Order</Title>
      <Details label="Order" rows={orderRows(order, warehouse, name)} />
      <Title order={3}>Recipient</Title>
      <Details label="Recipient" rows={recipientRows(order)} />
      {order.parcel && (
        <>
          <Title order={3}>Parcel</Title>
          <Details label="Parcel" rows={parcelRows(order.parcel)} />
        </>
      )}
    </Stack>
  );
}

/** UC-FULFILLMENT-009, detail, with the actions of UC-FULFILLMENT-003 and 014. */
export function StaffOrderDetailPage() {
  const { orderId = '' } = useParams();
  return <StaffOrderDetail key={orderId} orderId={orderId} />;
}

function StaffOrderDetail({ orderId }: { orderId: string }) {
  const query = useStaffOrder(orderId);

  const back = (
    <Button component={Link} to={STAFF_ORDERS_PATH} variant="default">
      Back to orders
    </Button>
  );

  if (!query.data) {
    return query.error ? (
      <Stack align="flex-start">
        <ErrorState message={errorMessage(query.error)} onRetry={() => void query.refetch()} />
        {back}
      </Stack>
    ) : (
      <LoadingState />
    );
  }

  return (
    <Stack>
      {query.error && (
        <Alert color="red" title="Could not refresh the order" role="alert">
          {errorMessage(query.error)}
        </Alert>
      )}
      <Order
        order={query.data}
        refresh={
          <>
            {back}
            <Button
              variant="default"
              loading={query.isFetching}
              onClick={() => void query.refetch()}
            >
              Refresh
            </Button>
          </>
        }
      />
    </Stack>
  );
}
