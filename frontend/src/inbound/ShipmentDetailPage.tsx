import { Alert, Button, Group, Stack, Table, Title } from '@mantine/core';
import { useState } from 'react';
import { Link, useParams } from 'react-router-dom';
import { formatAddress } from '../address/address';
import { errorMessage } from '../api/problemMessages';
import { ErrorState } from '../components/ErrorState';
import { LoadingState } from '../components/LoadingState';
import { HistoryPanel } from '../history/HistoryPanel';
import { formatDateTime } from '../products/labels';
import { useShipment } from './api';
import { InspectionResult } from './InspectionResult';
import { cancelReasonLabel, formatDate } from './labels';
import { ShipmentActions } from './ShipmentActions';
import { ShipmentLines } from './ShipmentLines';
import { ShipmentPackages } from './ShipmentPackages';
import { ShipmentStatusBadge } from './ShipmentStatusBadge';
import type { Shipment } from './types';

function headerRows(shipment: Shipment): [string, string][] {
  const times: [string, string | undefined][] = [
    ['Created', shipment.createdAt],
    ['Submitted', shipment.submittedAt],
    ['Received', shipment.receivedAt],
    ['Inspected', shipment.inspectedAt],
    ['Completed', shipment.completedAt],
    ['Cancelled', shipment.cancelledAt],
  ];
  return [
    ['Ship to', formatAddress(shipment.shipTo)],
    [
      'Expected arrival',
      shipment.expectedArrivalDate ? formatDate(shipment.expectedArrivalDate) : '-',
    ],
    ...times.flatMap(([label, at]): [string, string][] =>
      at ? [[label, formatDateTime(at)]] : [],
    ),
    ...(shipment.cancelReasonCode
      ? [['Cancellation reason', cancelReasonLabel(shipment.cancelReasonCode)] as [string, string]]
      : []),
    ...(shipment.cancelReason
      ? [['Your cancellation note', shipment.cancelReason] as [string, string]]
      : []),
  ];
}

/** UC-INBOUND-006: one shipment with the progress per line. */
export function ShipmentDetailPage({ basePath }: { basePath: string }) {
  const { shipmentId = '' } = useParams();
  return <ShipmentDetail key={shipmentId} basePath={basePath} shipmentId={shipmentId} />;
}

function ShipmentDetail({ basePath, shipmentId }: { basePath: string; shipmentId: string }) {
  const query = useShipment(shipmentId);
  const shipment = query.data;
  // The address the seller saw when submitting: the submit may move the shipment (UC-INBOUND-003 A1).
  const [addressAtSubmit, setAddressAtSubmit] = useState<string>();

  const back = (
    <Button component={Link} to={basePath} variant="default">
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
          <ShipmentActions
            shipment={shipment}
            basePath={basePath}
            onSubmitting={(seen) => setAddressAtSubmit(formatAddress(seen.shipTo))}
          />
        </Group>
      </Group>
      {shipment.status === 'SUBMITTED' &&
        addressAtSubmit !== undefined &&
        addressAtSubmit !== formatAddress(shipment.shipTo) && (
          <Alert color="orange" title="The shipping address changed" role="alert">
            Send the packages to the new address: {formatAddress(shipment.shipTo)}
          </Alert>
        )}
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
      <InspectionResult lines={shipment.lines} />
      <Title order={3}>Packages</Title>
      <ShipmentPackages
        packages={shipment.packages}
        receivedCount={shipment.packagesReceivedCount}
      />
      <HistoryPanel resourceType="INBOUND_SHIPMENT" resourceId={shipment.id} />
    </Stack>
  );
}
