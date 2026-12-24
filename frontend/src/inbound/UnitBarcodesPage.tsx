import { Button, Group, Stack, Table, Title } from '@mantine/core';
import { Link, useParams } from 'react-router-dom';
import { errorMessage } from '../api/problemMessages';
import { Code128Barcode } from '../components/Code128Barcode';
import { EmptyState } from '../components/EmptyState';
import { ErrorState } from '../components/ErrorState';
import { LoadingState } from '../components/LoadingState';
import { STAFF_SHIPMENTS_PATH } from './access';
import classes from './barcodes.module.css';
import { OUTCOME_LABELS, REJECTION_REASON_LABELS } from './labels';
import { useStaffShipment } from './staffApi';

/** The barcodes the inspection created, per line in the order of labelling (UC-INBOUND-009, BR-8). */
export function UnitBarcodesPage() {
  const { shipmentId = '' } = useParams();
  const query = useStaffShipment(shipmentId);
  const shipment = query.data;
  const back = (
    <Button component={Link} to={`${STAFF_SHIPMENTS_PATH}/${shipmentId}`} variant="default">
      Back to the shipment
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

  const lines = shipment.lines.filter((line) => line.units.length > 0);
  if (lines.length === 0) {
    return (
      <EmptyState
        title="No unit barcodes"
        description="Barcodes are created when serialized products are inspected."
        action={back}
      />
    );
  }

  return (
    <Stack className={classes.page}>
      <Group justify="space-between">
        <Title order={2}>Unit barcodes of {shipment.shipmentNumber}</Title>
        <Group className={classes.screenOnly}>
          {back}
          <Button onClick={() => window.print()}>Print</Button>
        </Group>
      </Group>
      {lines.map((line) => {
        const title = `Line ${line.lineNo}: ${line.sku} - ${line.productName}`;
        return (
          <Stack key={line.id} gap="xs">
            <Title order={3}>{title}</Title>
            <Table.ScrollContainer minWidth={640} type="native" className={classes.scroll}>
              <Table withTableBorder aria-label={title}>
                <Table.Thead>
                  <Table.Tr>
                    <Table.Th>Unit</Table.Th>
                    <Table.Th>Barcode</Table.Th>
                    <Table.Th>Outcome</Table.Th>
                    <Table.Th>Serial number</Table.Th>
                    <Table.Th>Reason</Table.Th>
                  </Table.Tr>
                </Table.Thead>
                <Table.Tbody>
                  {[...line.units]
                    .sort((a, b) => a.index - b.index)
                    .map((unit) => (
                      <Table.Tr key={unit.unitId} className={classes.row}>
                        <Table.Td>{unit.index + 1}</Table.Td>
                        <Table.Td>
                          <Code128Barcode value={unit.barcode} />
                        </Table.Td>
                        <Table.Td>{OUTCOME_LABELS[unit.outcome]}</Table.Td>
                        <Table.Td className={classes.serial}>
                          {unit.manufacturerSerial ?? '-'}
                        </Table.Td>
                        <Table.Td>
                          {unit.reasonCode ? REJECTION_REASON_LABELS[unit.reasonCode] : '-'}
                        </Table.Td>
                      </Table.Tr>
                    ))}
                </Table.Tbody>
              </Table>
            </Table.ScrollContainer>
          </Stack>
        );
      })}
    </Stack>
  );
}
