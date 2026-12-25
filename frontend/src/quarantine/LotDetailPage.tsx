import { Alert, Anchor, Badge, Button, Group, Stack, Table, Text, Title } from '@mantine/core';
import type { ReactNode } from 'react';
import { Link, useLocation, useParams } from 'react-router-dom';
import { errorMessage } from '../api/problemMessages';
import { ErrorState } from '../components/ErrorState';
import { LoadingState } from '../components/LoadingState';
import { STAFF_SHIPMENTS_PATH } from '../inbound/access';
import { REJECTION_REASON_LABELS } from '../inbound/labels';
import classes from '../inbound/staff.module.css';
import { LOCATIONS_PATH } from '../locations/paths';
import { NotFound } from '../pages/NotFound';
import { STAFF_ORDERS_PATH } from '../orders/staffAccess';
import { useStaffNames } from '../orders/staffNames';
import { useProduct } from '../products/api';
import { formatDateTime } from '../products/labels';
import { STAFF_SELLERS_PATH } from '../sellers/paths';
import { Wrap } from '../stock/Wrap';
import { useWarehouse } from '../warehouses/api';
import { useLot } from './api';
import { DECISION_LABELS, quantityText, UNIT_STATUS_LABELS } from './labels';
import { LotStatusBadge } from './LotStatusBadge';
import { QUARANTINE_PATH } from './paths';
import { RecordDisposalAction } from './RecordDisposalAction';
import { SellerCompany } from './SellerCompany';
import type { LotDetail } from './types';

const UUID = /^[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}$/i;

function TouchLink({ to, children }: { to: string; children: ReactNode }) {
  return (
    <Anchor component={Link} to={to} className={classes.rowLink}>
      {children}
    </Anchor>
  );
}

function Facts({ label, rows }: { label: string; rows: [string, ReactNode][] }) {
  return (
    <Table variant="vertical" withTableBorder aria-label={label}>
      <Table.Tbody>
        {rows.map(([name, value]) => (
          <Table.Tr key={name}>
            <Table.Th w={{ base: 140, sm: 220 }}>{name}</Table.Th>
            <Table.Td>
              <Wrap>{value}</Wrap>
            </Table.Td>
          </Table.Tr>
        ))}
      </Table.Tbody>
    </Table>
  );
}

function Overview({ lot }: { lot: LotDetail }) {
  const warehouse = useWarehouse(lot.warehouseId).data;
  // the name is a convenience: the catalog may not know the product (yet), the SKU is on the lot
  const product = useProduct(lot.productId).data;

  let source: ReactNode = 'Stock adjustment';
  if (lot.sourceType === 'INSPECTION') {
    const number = lot.sourceShipmentNumber ?? 'inbound shipment';
    source = lot.sourceShipmentId ? (
      <Group gap="xs">
        Inspection of
        <TouchLink to={`${STAFF_SHIPMENTS_PATH}/${lot.sourceShipmentId}`}>{number}</TouchLink>
      </Group>
    ) : (
      `Inspection of ${number}`
    );
  }

  return (
    <Facts
      label="Lot"
      rows={[
        [
          'Product',
          <Group gap="xs">
            <TouchLink to={`/warehouse/products/${lot.productId}`}>{lot.sku}</TouchLink>
            {product?.name}
          </Group>,
        ],
        ['Quantity', quantityText(lot.quantity)],
        ['Warehouse', warehouse ? `${warehouse.code} - ${warehouse.name}` : 'Not known yet'],
        [
          'Location',
          <TouchLink to={`${LOCATIONS_PATH}/${lot.locationId}`}>
            {lot.locationCode ?? 'Not known yet'}
          </TouchLink>,
        ],
        [
          'Seller',
          <Group gap="xs">
            <TouchLink to={`${STAFF_SELLERS_PATH}/${lot.sellerId}`}>
              <SellerCompany sellerId={lot.sellerId} />
            </TouchLink>
            <TouchLink to={`${QUARANTINE_PATH}?status=ALL&sellerId=${lot.sellerId}`}>
              All lots of this seller
            </TouchLink>
          </Group>,
        ],
        ['Source', source],
        ['Created', formatDateTime(lot.createdAt)],
      ]}
    />
  );
}

function Goods({ lot }: { lot: LotDetail }) {
  return (
    <>
      <Title order={3}>Reasons</Title>
      <Text c="dimmed">The seller sees these reasons and notes.</Text>
      <Table.ScrollContainer minWidth={480}>
        <Table withTableBorder aria-label="Reasons">
          <Table.Thead>
            <Table.Tr>
              <Table.Th>Reason</Table.Th>
              <Table.Th>Units</Table.Th>
              <Table.Th>Note</Table.Th>
            </Table.Tr>
          </Table.Thead>
          <Table.Tbody>
            {lot.reasons.map((reason, index) => (
              <Table.Tr key={index}>
                <Table.Td>
                  {REJECTION_REASON_LABELS[reason.reasonCode] ?? reason.reasonCode}
                </Table.Td>
                <Table.Td>{reason.quantity.toLocaleString('en-US')}</Table.Td>
                <Table.Td>
                  <Wrap miw={160}>{reason.note ?? '-'}</Wrap>
                </Table.Td>
              </Table.Tr>
            ))}
          </Table.Tbody>
        </Table>
      </Table.ScrollContainer>

      {lot.units.length > 0 && (
        <>
          <Title order={3}>Units</Title>
          <Table.ScrollContainer minWidth={640}>
            <Table withTableBorder aria-label="Units">
              <Table.Thead>
                <Table.Tr>
                  <Table.Th>Barcode</Table.Th>
                  <Table.Th>Manufacturer serial</Table.Th>
                  <Table.Th>Reason</Table.Th>
                  <Table.Th>Status</Table.Th>
                </Table.Tr>
              </Table.Thead>
              <Table.Tbody>
                {lot.units.map((unit) => (
                  <Table.Tr key={unit.unitId}>
                    <Table.Td>
                      <Wrap miw={160}>{unit.barcode}</Wrap>
                    </Table.Td>
                    <Table.Td>
                      <Wrap miw={120}>{unit.manufacturerSerial ?? '-'}</Wrap>
                    </Table.Td>
                    <Table.Td>
                      {unit.reasonCode
                        ? (REJECTION_REASON_LABELS[unit.reasonCode] ?? unit.reasonCode)
                        : '-'}
                    </Table.Td>
                    <Table.Td>
                      <Badge color="gray" miw="max-content">
                        {UNIT_STATUS_LABELS[unit.status] ?? unit.status}
                      </Badge>
                    </Table.Td>
                  </Table.Tr>
                ))}
              </Table.Tbody>
            </Table>
          </Table.ScrollContainer>
        </>
      )}

      <Title order={3}>Photos</Title>
      {/* The attachment viewer of #133 goes here, showing `lot.attachmentIds`. */}
      <Text>
        {lot.attachmentIds.length === 0
          ? 'This lot has no photos.'
          : `This lot has ${lot.attachmentIds.length} ${
              lot.attachmentIds.length === 1 ? 'photo' : 'photos'
            }. Photos cannot be viewed here yet.`}
      </Text>
    </>
  );
}

function ReturnDetails({ lot }: { lot: LotDetail }) {
  const recipient = lot.returnRecipient;
  if (!recipient) return null;
  const { line1, line2, postalCode, city, region, country } = recipient.address;
  const rows: [string, ReactNode][] = [
    ['Recipient', recipient.name],
    [
      'Address',
      [line1, line2, `${postalCode} ${city}`, region, country].filter(Boolean).join(', '),
    ],
    ['Phone', recipient.phone],
    ['E-mail', recipient.email],
  ];
  if (lot.returnOrderId) {
    rows.push([
      'Return order',
      <TouchLink to={`${STAFF_ORDERS_PATH}/${lot.returnOrderId}`}>Open the return order</TouchLink>,
    ]);
  }
  if (lot.returnPickedAt) rows.push(['Picked', formatDateTime(lot.returnPickedAt)]);
  if (lot.returnedAt) rows.push(['Returned', formatDateTime(lot.returnedAt)]);
  if (lot.returnCarrier) rows.push(['Carrier', lot.returnCarrier]);
  if (lot.returnTrackingNumber) rows.push(['Tracking number', lot.returnTrackingNumber]);
  return (
    <>
      <Title order={3}>Return</Title>
      <Facts label="Return" rows={rows} />
    </>
  );
}

function Decision({ lot }: { lot: LotDetail }) {
  return (
    <>
      <Title order={3}>Seller's decision</Title>
      {lot.decision ? (
        <Text>
          {DECISION_LABELS[lot.decision] ?? lot.decision}
          {lot.decidedAt && ` (decided ${formatDateTime(lot.decidedAt)})`}
        </Text>
      ) : (
        <Text>The seller has not decided yet. The goods stay in quarantine until then.</Text>
      )}
    </>
  );
}

function LotCard({
  lot,
  listSearch,
  readError,
  reading,
  onReload,
}: {
  lot: LotDetail;
  listSearch: string;
  readError: unknown;
  reading: boolean;
  onReload: () => void;
}) {
  const staffName = useStaffNames(lot.disposedByUserId ? [lot.disposedByUserId] : []);
  const disposedBy = lot.disposedByUserId ? staffName(lot.disposedByUserId) : undefined;

  return (
    <Stack>
      <Group justify="space-between">
        <Group>
          <Title order={2}>Lot {lot.lotNumber}</Title>
          <LotStatusBadge status={lot.status} />
        </Group>
        <Group>
          <Button component={Link} to={`${QUARANTINE_PATH}${listSearch}`} variant="default">
            Back to quarantine
          </Button>
          <RecordDisposalAction
            lot={lot}
            disposedBy={disposedBy}
            readFailed={Boolean(readError)}
            reading={reading}
            onReload={onReload}
          />
        </Group>
      </Group>
      {readError ? (
        <Alert color="red" title="Could not refresh the lot" role="alert">
          <Stack gap="xs" align="flex-start">
            {errorMessage(readError)}
            <Button variant="default" onClick={onReload}>
              Try again
            </Button>
          </Stack>
        </Alert>
      ) : null}
      <Overview lot={lot} />
      <Decision lot={lot} />
      {lot.disposedAt && (
        <>
          <Title order={3}>Disposal</Title>
          <Facts
            label="Disposal"
            rows={[
              ['Recorded', formatDateTime(lot.disposedAt)],
              ['Recorded by', disposedBy ?? '-'],
              ['Staff note (the seller never sees it)', lot.disposalNote ?? 'No note'],
            ]}
          />
        </>
      )}
      <ReturnDetails lot={lot} />
      <Goods lot={lot} />
    </Stack>
  );
}

function LotView({ lotId }: { lotId: string }) {
  const listSearch = (useLocation().state as { listSearch?: string } | null)?.listSearch ?? '';
  const query = useLot(lotId);
  const lot = query.data;

  if (!lot) {
    return query.error ? (
      <Stack align="center">
        <ErrorState message={errorMessage(query.error)} onRetry={() => void query.refetch()} />
        <Button component={Link} to={`${QUARANTINE_PATH}${listSearch}`} variant="default">
          Back to quarantine
        </Button>
      </Stack>
    ) : (
      <LoadingState />
    );
  }
  return (
    <LotCard
      lot={lot}
      listSearch={listSearch}
      readError={query.error}
      reading={query.isFetching}
      onReload={() => void query.refetch()}
    />
  );
}

/** UC-INVENTORY-005 (staff detail) with the disposal of UC-INVENTORY-007. */
export function LotDetailPage() {
  const { lotId = '' } = useParams();
  if (!UUID.test(lotId)) return <NotFound />;
  return <LotView key={lotId} lotId={lotId} />;
}
