import { Alert, Anchor, Button, Group, Stack, Table, Title } from '@mantine/core';
import type { ReactNode } from 'react';
import { Link, useParams } from 'react-router-dom';
import { formatAddress } from '../address/address';
import { errorMessage } from '../api/problemMessages';
import { ErrorState } from '../components/ErrorState';
import { LoadingState } from '../components/LoadingState';
import { formatDateTime } from '../products/labels';
import { STAFF_SELLERS_PATH } from '../sellers/paths';
import { STAFF_SHIPMENTS_PATH, useStaffShipmentRights } from './access';
import { formatDate, STAFF_CANCEL_REASONS, STATUS_LABELS } from './labels';
import { SellerName } from './SellerName';
import { ShipmentLines } from './ShipmentLines';
import { ShipmentPackages } from './ShipmentPackages';
import { ShipmentStatusBadge } from './ShipmentStatusBadge';
import classes from './staff.module.css';
import { useStaffShipment } from './staffApi';
import { StaffCancelAction } from './StaffCancelAction';
import type { CancelReasonCode, StaffShipment } from './types';

function headerRows(s: StaffShipment): [string, ReactNode][] {
  const warehouse = [s.warehouseCode, s.warehouseName].filter(Boolean).join(' - ');
  const events: [string, string | undefined, string | undefined][] = [
    ['Created', s.createdAt, undefined],
    ['Submitted', s.submittedAt, undefined],
    ['Received', s.receivedAt, s.receivedByUserId],
    ['Inspected', s.inspectedAt, s.inspectedByUserId],
    ['Completed', s.completedAt, s.completedByUserId],
    ['Cancelled', s.cancelledAt, s.cancelledByUserId],
  ];
  const rows: [string, ReactNode][] = [
    [
      'Seller',
      <Anchor
        component={Link}
        to={`${STAFF_SELLERS_PATH}/${s.sellerId}`}
        className={classes.rowLink}
      >
        <SellerName sellerId={s.sellerId} />
      </Anchor>,
    ],
    ['Warehouse', warehouse || s.warehouseId],
    ['Ship to', formatAddress(s.shipTo)],
    ['Expected arrival', s.expectedArrivalDate ? formatDate(s.expectedArrivalDate) : '-'],
  ];
  if (s.quarantineLocationId) {
    rows.push(['Quarantine location', s.quarantineLocationCode ?? s.quarantineLocationId]);
  }
  for (const [label, at, userId] of events) {
    if (at) rows.push([label, `${formatDateTime(at)}${userId ? ` by user ${userId}` : ''}`]);
  }
  if (s.cancelledFromStatus) {
    rows.push(['Cancelled while', STATUS_LABELS[s.cancelledFromStatus] ?? s.cancelledFromStatus]);
  }
  if (s.cancelReasonCode) {
    const code = s.cancelReasonCode;
    rows.push(['Cancellation reason', STAFF_CANCEL_REASONS[code as CancelReasonCode] ?? code]);
  }
  if (s.cancelReason) rows.push(["Seller's cancellation note", s.cancelReason]);
  if (s.cancelNote) rows.push(['Staff note', s.cancelNote]);
  return rows;
}

/** UC-INBOUND-007, detail, with the actions of UC-INBOUND-005 and 008 to 010. */
export function StaffShipmentDetailPage() {
  const { shipmentId = '' } = useParams();
  return <StaffShipmentDetail key={shipmentId} shipmentId={shipmentId} />;
}

function StaffShipmentDetail({ shipmentId }: { shipmentId: string }) {
  const query = useStaffShipment(shipmentId);
  const rights = useStaffShipmentRights();
  const shipment = query.data;

  const back = (
    <Button component={Link} to={STAFF_SHIPMENTS_PATH} variant="default">
      Back to inbound shipments
    </Button>
  );

  if (!shipment) {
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
      <Group justify="space-between">
        <Group>
          <Title order={2}>{shipment.shipmentNumber}</Title>
          <ShipmentStatusBadge status={shipment.status} />
        </Group>
        <Group>
          {back}
          {rights.receive && shipment.status === 'SUBMITTED' && (
            <Button component={Link} to={`${STAFF_SHIPMENTS_PATH}/${shipment.id}/receive`}>
              Receive
            </Button>
          )}
          {rights.inspect && shipment.status === 'RECEIVED' && (
            <Button component={Link} to={`${STAFF_SHIPMENTS_PATH}/${shipment.id}/inspect`}>
              Inspect
            </Button>
          )}
          {rights.putAway && shipment.status === 'INSPECTED' && (
            <Button component={Link} to={`${STAFF_SHIPMENTS_PATH}/${shipment.id}/put-away`}>
              Put away
            </Button>
          )}
          {shipment.lines.some((line) => line.units.length > 0) && (
            <Button component={Link} to={`${STAFF_SHIPMENTS_PATH}/${shipment.id}/barcodes`}>
              Unit barcodes
            </Button>
          )}
          {rights.cancel && <StaffCancelAction shipment={shipment} />}
        </Group>
      </Group>
      {shipment.hasDiscrepancy && (
        <Alert color="orange" title="Count difference" role="alert">
          The received quantity differs from the expected quantity. The affected lines are
          highlighted.
        </Alert>
      )}
      <Table variant="vertical" withTableBorder>
        <Table.Tbody>
          {headerRows(shipment).map(([label, value]) => (
            <Table.Tr key={label}>
              <Table.Th w={220}>{label}</Table.Th>
              <Table.Td>{value}</Table.Td>
            </Table.Tr>
          ))}
        </Table.Tbody>
      </Table>
      <Title order={3}>Products</Title>
      <ShipmentLines lines={shipment.lines} />
      <Title order={3}>Packages</Title>
      <ShipmentPackages
        packages={shipment.packages}
        receivedCount={shipment.packagesReceivedCount}
      />
    </Stack>
  );
}
