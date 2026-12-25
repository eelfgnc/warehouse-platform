import { Alert, Button, Group, Stack, Table, Title } from '@mantine/core';
import { Link, useParams } from 'react-router-dom';
import { formatAddress } from '../address/address';
import { errorMessage } from '../api/problemMessages';
import { AttachmentGallery } from '../attachments/AttachmentGallery';
import { ErrorState } from '../components/ErrorState';
import { LoadingState } from '../components/LoadingState';
import { HistoryPanel } from '../history/HistoryPanel';
import { formatDateTime } from '../products/labels';
import { useOrder } from './api';
import { CancelOrderAction } from './CancelOrderAction';
import { cancelledByLabel, cancelReasonLabel, STATUS_LABELS, TYPE_LABELS } from './labels';
import { OrderHold } from './OrderHold';
import { OrderStatusBadge } from './OrderStatusBadge';
import type { Order, OrderLine } from './types';

type Row = [string, string];

const present = (rows: [string, string | undefined][]): Row[] =>
  rows.filter((row): row is Row => Boolean(row[1]));
const time = (iso: string | undefined) => (iso ? formatDateTime(iso) : undefined);

function orderRows(order: Order): Row[] {
  return present([
    ['Type', TYPE_LABELS[order.type] ?? order.type],
    ['External reference', order.externalOrderReference],
    ['Sales channel', order.salesChannel],
    ['Carrier', order.carrier],
    ['Tracking number', order.trackingNumber],
    ['Created', time(order.createdAt)],
    ['Last updated', time(order.updatedAt)],
    ['Ready for picking', time(order.readyForPickingAt)],
    ['Picking started', time(order.pickingStartedAt)],
    ['Picked', time(order.pickedAt)],
    ['Packed', time(order.packedAt)],
    ['Shipped', time(order.shippedAt)],
  ]);
}

function cancellationRows(order: Order): Row[] {
  const { cancelledByRole: role, cancellationReasonCode: code, cancelledFromStatus: from } = order;
  return present([
    ['Cancelled', time(order.cancelledAt)],
    ['Cancelled by', role && cancelledByLabel(role)],
    ['Status before', from && STATUS_LABELS[from]],
    ['Cancellation reason', code && cancelReasonLabel(code)],
    ['Your cancellation note', order.cancellationReason],
  ]);
}

function recipientRows({ recipient }: Order): Row[] {
  return present([
    ['Name', recipient.name],
    ['Phone', recipient.phone],
    ['E-mail', recipient.email],
    ['Address', formatAddress(recipient.address)],
  ]);
}

function Details({ label, rows }: { label: string; rows: Row[] }) {
  return (
    <Table variant="vertical" withTableBorder aria-label={label}>
      <Table.Tbody>
        {rows.map(([name, value]) => (
          <Table.Tr key={name}>
            <Table.Th w={220}>{name}</Table.Th>
            <Table.Td>{value}</Table.Td>
          </Table.Tr>
        ))}
      </Table.Tbody>
    </Table>
  );
}

function Lines({ lines }: { lines: OrderLine[] }) {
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
          {lines.map((line) => (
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

/** UC-FULFILLMENT-002: one order, with the seller's commands (UC-FULFILLMENT-003 and 004). */
export function OrderDetailPage({ basePath }: { basePath: string }) {
  const { orderId = '' } = useParams();
  return <OrderDetail key={orderId} basePath={basePath} orderId={orderId} />;
}

function OrderDetail({ basePath, orderId }: { basePath: string; orderId: string }) {
  const query = useOrder(orderId);
  const order = query.data;

  const back = (
    <Button component={Link} to={basePath} variant="default">
      Back to orders
    </Button>
  );

  if (!order) {
    return query.error ? (
      <Stack align="flex-start">
        <ErrorState message={errorMessage(query.error)} onRetry={() => void query.refetch()} />
        {back}
      </Stack>
    ) : (
      <LoadingState />
    );
  }

  // The reservation result arrives asynchronously (UC-FULFILLMENT-005/006): the seller refreshes.
  const awaiting = order.status === 'AWAITING_RESERVATION';
  const cancelled = cancellationRows(order);

  return (
    <Stack>
      <Group justify="space-between">
        <Group>
          <Title order={2}>{order.orderNumber}</Title>
          <OrderStatusBadge status={order.status} />
        </Group>
        <Group>
          {back}
          <Button variant="default" loading={query.isFetching} onClick={() => void query.refetch()}>
            Refresh
          </Button>
          <CancelOrderAction order={order} />
        </Group>
      </Group>
      {query.error && (
        <Alert color="red" title="Could not refresh the order" role="alert">
          {errorMessage(query.error)}
        </Alert>
      )}
      {awaiting && (
        <Alert color="blue" role="status">
          The stock for this order is being reserved. This can take a moment; select Refresh to see
          the result.
        </Alert>
      )}
      <OrderHold order={order} />
      <Details label="Order" rows={orderRows(order)} />
      {cancelled.length > 0 && (
        <>
          <Title order={3}>Cancellation</Title>
          <Details label="Cancellation" rows={cancelled} />
        </>
      )}
      <Title order={3}>Recipient</Title>
      <Details label="Recipient" rows={recipientRows(order)} />
      <Title order={3}>Products</Title>
      <Lines lines={order.lines} />
      {order.packingAttachmentIds.length > 0 && (
        <>
          <Title order={3}>Packing photos</Title>
          <AttachmentGallery ids={order.packingAttachmentIds} label="Packing photos" />
        </>
      )}
      <HistoryPanel resourceType="FULFILLMENT_ORDER" resourceId={order.id} />
    </Stack>
  );
}
