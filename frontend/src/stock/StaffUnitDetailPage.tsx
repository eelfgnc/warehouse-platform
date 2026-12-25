import { Alert, Anchor, Button, Group, Stack, Table, Title } from '@mantine/core';
import type { ReactNode } from 'react';
import { Link, useLocation, useParams } from 'react-router-dom';
import { errorMessage } from '../api/problemMessages';
import { ErrorState } from '../components/ErrorState';
import { LoadingState } from '../components/LoadingState';
import classes from '../inbound/staff.module.css';
import { SellerName } from '../inbound/SellerName';
import { LOCATIONS_PATH } from '../locations/paths';
import { formatDateTime } from '../products/labels';
import { STAFF_SELLERS_PATH } from '../sellers/paths';
import { useWarehouse } from '../warehouses/api';
import { useStaffUnit } from './staffApi';
import { STAFF_STATUS_LABELS } from './staffLabels';
import { STAFF_UNITS_PATH } from './staffPaths';
import type { StaffUnitDetail } from './staffTypes';
import { StaffUnitHistory } from './StaffUnitHistory';
import { UnitStatusBadge } from './UnitStatusBadge';
import { Wrap } from './Wrap';

function Facts({ unit }: { unit: StaffUnitDetail }) {
  const warehouse = useWarehouse(unit.warehouseId).data;
  const link = (to: string, text: ReactNode) => (
    <Anchor component={Link} to={to} className={classes.rowLink}>
      {text}
    </Anchor>
  );
  const rows: [string, ReactNode][] = [
    [
      'Location',
      unit.locationId
        ? link(`${LOCATIONS_PATH}/${unit.locationId}`, unit.locationCode ?? 'Not known yet')
        : 'No location: the unit has left it',
    ],
    [
      unit.locationId ? 'Warehouse' : 'Last warehouse',
      warehouse ? `${warehouse.code} - ${warehouse.name}` : unit.warehouseId,
    ],
    ['Product', link(`/warehouse/products/${unit.productId}`, unit.sku ?? 'Details not known yet')],
    ['Manufacturer serial', unit.manufacturerSerial ?? '-'],
    [
      'Seller',
      link(`${STAFF_SELLERS_PATH}/${unit.sellerId}`, <SellerName sellerId={unit.sellerId} />),
    ],
    ...(unit.reservationId ? [['Reservation ID', unit.reservationId] as [string, string]] : []),
    ...(unit.quarantineLotId
      ? [['Quarantine lot ID', unit.quarantineLotId] as [string, string]]
      : []),
    ['Last changed', formatDateTime(unit.updatedAt)],
  ];

  return (
    <Table variant="vertical" withTableBorder aria-label="Unit">
      <Table.Tbody>
        {rows.map(([name, value]) => (
          <Table.Tr key={name}>
            <Table.Th w={{ base: 120, sm: 220 }}>{name}</Table.Th>
            <Table.Td>
              <Wrap>{value}</Wrap>
            </Table.Td>
          </Table.Tr>
        ))}
      </Table.Tbody>
    </Table>
  );
}

/** UC-INVENTORY-003: one unit with where it is and its full history. */
export function StaffUnitDetailPage() {
  const { unitId = '' } = useParams();
  const listSearch = (useLocation().state as { listSearch?: string } | null)?.listSearch ?? '';
  const query = useStaffUnit(unitId);
  const unit = query.data;

  const back = (
    <Button component={Link} to={`${STAFF_UNITS_PATH}${listSearch}`} variant="default">
      Back to units
    </Button>
  );

  if (!unit) {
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
          <Title order={2}>{unit.barcode}</Title>
          <UnitStatusBadge status={unit.status} labels={STAFF_STATUS_LABELS} />
        </Group>
        {back}
      </Group>
      {query.error && (
        <Alert color="red" title="Could not refresh the unit" role="alert">
          {errorMessage(query.error)}
        </Alert>
      )}
      <Facts unit={unit} />
      <Title order={3}>History</Title>
      <StaffUnitHistory key={unit.unitId} entries={unit.history} />
    </Stack>
  );
}
