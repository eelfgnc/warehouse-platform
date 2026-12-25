import { Alert, Button, Group, Stack, Table, Text, Title } from '@mantine/core';
import type { ReactNode } from 'react';
import { Link, useParams } from 'react-router-dom';
import { errorMessage } from '../api/problemMessages';
import { AttachmentGallery } from '../attachments/AttachmentGallery';
import { ErrorState } from '../components/ErrorState';
import { LoadingState } from '../components/LoadingState';
import { REJECTION_REASON_LABELS } from '../inbound/labels';
import { SellerName } from '../inbound/SellerName';
import { useLocationDetail } from '../locations/api';
import { LOCATIONS_PATH } from '../locations/paths';
import { useStaffNames } from '../orders/staffNames';
import { formatDateTime } from '../products/labels';
import { isUuid } from '../stock/staffFilters';
import { STAFF_UNITS_PATH } from '../stock/staffPaths';
import { Wrap } from '../stock/Wrap';
import { useWarehouses } from '../warehouses/api';
import { useCanAdjustStock } from './access';
import { useAdjustment, useAdjustmentLot } from './api';
import { Change } from './Change';
import { REASON_LABELS } from './labels';
import { ADJUSTMENTS_PATH, adjustPath, NEW_ADJUSTMENT_PATH } from './paths';
import type { AdjustmentDetail } from './types';

const WAREHOUSE_SORT = ['code,asc'];

/** The statuses of a lot, worded as on the quarantine screens. */
const LOT_STATUS_LABELS = {
  AWAITING_DECISION: 'Awaiting decision',
  DISPOSAL_REQUESTED: 'To be disposed of',
  RETURN_REQUESTED: 'To be returned',
  DISPOSED: 'Disposed of',
  RETURNED: 'Returned to the seller',
} as const;

/** By its ID while the number is being read, or when it cannot be. */
function Lot({ lotId }: { lotId: string }) {
  const lot = useAdjustmentLot(lotId);
  if (lot.data) return `${lot.data.lotNumber}: ${LOT_STATUS_LABELS[lot.data.status]}`;
  if (lot.error) {
    return (
      <Group>
        <Text>
          {lotId}. {errorMessage(lot.error)}
        </Text>
        <Button variant="default" onClick={() => void lot.refetch()}>
          Load the lot again
        </Button>
      </Group>
    );
  }
  return lotId;
}

function Adjustment({ adjustment }: { adjustment: AdjustmentDetail }) {
  const nameOf = useStaffNames([adjustment.adjustedByUserId]);
  const canAdjust = useCanAdjustStock();
  const warehouse = useWarehouses(WAREHOUSE_SORT).data?.find(
    (w) => w.id === adjustment.warehouseId,
  );
  const quarantine = useLocationDetail(adjustment.quarantineLocationId ?? '').data;
  const location = (id: string, code: string | undefined) => (
    <Button component={Link} to={`${LOCATIONS_PATH}/${id}`} variant="default">
      {code ?? 'Not known yet'}
    </Button>
  );
  const damaged = adjustment.reasonCode === 'DAMAGED';
  const rows: [string, ReactNode][] = [
    ['SKU', adjustment.sku],
    ['Change', <Change delta={adjustment.quantityDelta} />],
    ['Reason', REASON_LABELS[adjustment.reasonCode]],
    ['Location', location(adjustment.locationId, adjustment.locationCode)],
    ['Warehouse', warehouse?.code ?? adjustment.warehouseId],
    ['Seller', <SellerName sellerId={adjustment.sellerId} />],
    ['Adjusted', formatDateTime(adjustment.adjustedAt)],
    ['Adjusted by', nameOf(adjustment.adjustedByUserId)],
    ['Staff note (staff only)', adjustment.note],
    ['Note to the seller', adjustment.sellerNote ?? '-'],
  ];
  if (damaged) {
    rows.push(
      [
        'Damage',
        adjustment.damageReasonCode ? REJECTION_REASON_LABELS[adjustment.damageReasonCode] : '-',
      ],
      [
        'Quarantine location',
        adjustment.quarantineLocationId
          ? location(adjustment.quarantineLocationId, quarantine?.code)
          : '-',
      ],
      [
        'Quarantine lot',
        adjustment.quarantineLotId ? <Lot lotId={adjustment.quarantineLotId} /> : '-',
      ],
    );
  }
  return (
    <Stack>
      <Table variant="vertical" withTableBorder>
        <Table.Tbody>
          {rows.map(([name, value]) => (
            <Table.Tr key={name}>
              <Table.Th w={180}>{name}</Table.Th>
              <Table.Td>
                <Wrap>{value}</Wrap>
              </Table.Td>
            </Table.Tr>
          ))}
        </Table.Tbody>
      </Table>
      {damaged && (
        <Text>
          The seller decides whether the goods of the lot are disposed of or returned to them.
        </Text>
      )}
      {adjustment.attachmentIds.length > 0 && (
        <>
          <Title order={3}>Photos</Title>
          <AttachmentGallery ids={adjustment.attachmentIds} label="Photos of the damage" />
        </>
      )}
      {adjustment.units.length > 0 && (
        <>
          <Title order={3}>Units</Title>
          <Group gap="xs" role="group" aria-label="Units">
            {adjustment.units.map((unit) => (
              <Button
                key={unit.unitId}
                component={Link}
                to={`${STAFF_UNITS_PATH}/${unit.unitId}`}
                variant="default"
                ff="monospace"
              >
                {unit.barcode}
              </Button>
            ))}
          </Group>
        </>
      )}
      <Text size="sm">
        An adjustment cannot be edited or deleted. A wrong one is corrected by another one.
      </Text>
      {canAdjust && (
        <Group>
          <Button
            component={Link}
            to={adjustPath(adjustment.productId, adjustment.locationId)}
            variant="default"
          >
            Adjust {adjustment.locationCode ?? 'this location'} again
          </Button>
          <Button component={Link} to={NEW_ADJUSTMENT_PATH} variant="default">
            Adjust other stock
          </Button>
        </Group>
      )}
    </Stack>
  );
}

function Loaded({ adjustmentId }: { adjustmentId: string }) {
  const adjustment = useAdjustment(adjustmentId);
  if (adjustment.data) return <Adjustment adjustment={adjustment.data} />;
  if (adjustment.error) {
    return (
      <ErrorState
        message={errorMessage(adjustment.error)}
        onRetry={() => void adjustment.refetch()}
      />
    );
  }
  return <LoadingState />;
}

export function AdjustmentDetailPage() {
  const { adjustmentId = '' } = useParams();
  return (
    <Stack maw={960}>
      <Group justify="space-between">
        <Title order={2}>Stock adjustment</Title>
        <Button component={Link} to={ADJUSTMENTS_PATH} variant="default">
          All adjustments
        </Button>
      </Group>
      {isUuid(adjustmentId) ? (
        <Loaded adjustmentId={adjustmentId} />
      ) : (
        <Alert color="red" role="alert" title="This address is not valid">
          Choose the adjustment in the list.
        </Alert>
      )}
    </Stack>
  );
}
