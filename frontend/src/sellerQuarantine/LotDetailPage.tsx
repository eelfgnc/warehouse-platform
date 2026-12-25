import { Alert, Anchor, Badge, Button, Group, Stack, Table, Text, Title } from '@mantine/core';
import type { ReactNode } from 'react';
import { Link, useLocation, useParams } from 'react-router-dom';
import { formatAddress } from '../address/address';
import { errorMessage } from '../api/problemMessages';
import { AttachmentGallery } from '../attachments/AttachmentGallery';
import { ErrorState } from '../components/ErrorState';
import { LoadingState } from '../components/LoadingState';
import { REJECTION_REASON_LABELS } from '../inbound/labels';
import { NotFound } from '../pages/NotFound';
import { useProduct } from '../products/api';
import { formatDateTime } from '../products/labels';
import { STATUS_LABELS } from '../stock/labels';
import { Wrap } from '../stock/Wrap';
import { useLot } from './api';
import { DecisionAction } from './DecisionAction';
import { DECISION_LABELS, quantityText } from './labels';
import { LotStatusBadge } from './LotStatusBadge';
import { SELLER_QUARANTINE_PATH } from './paths';
import type { LotDetail } from './types';

const UUID = /^[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}$/i;

function Facts({ label, rows }: { label: string; rows: [string, ReactNode][] }) {
  return (
    <Table variant="vertical" withTableBorder aria-label={label}>
      <Table.Tbody>
        {rows.map(([name, value]) => (
          <Table.Tr key={name}>
            <Table.Th w={{ base: 130, sm: 220 }}>{name}</Table.Th>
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
  // the name is a convenience: the catalog may not know the product (yet), the SKU is on the lot
  const product = useProduct(lot.productId).data;
  return (
    <Facts
      label="Lot"
      rows={[
        [
          'Product',
          <Group gap="xs">
            <Anchor component={Link} to={`/seller/products/${lot.productId}`} inherit>
              {lot.sku}
            </Anchor>
            {product?.name}
          </Group>,
        ],
        ['Quantity', quantityText(lot.quantity)],
        [
          'Source',
          lot.sourceType === 'INSPECTION'
            ? `Inspection of ${lot.sourceShipmentNumber ?? 'an inbound shipment'}`
            : 'Stock adjustment',
        ],
        ['Created', formatDateTime(lot.createdAt)],
      ]}
    />
  );
}

/** What was decided and what has happened since. */
function Progress({ lot }: { lot: LotDetail }) {
  if (!lot.decision) {
    return <Text>You have not decided yet. The goods stay in quarantine until you do.</Text>;
  }
  const rows: [string, ReactNode][] = [['Decision', DECISION_LABELS[lot.decision] ?? lot.decision]];
  if (lot.decidedAt) rows.push(['Decided', formatDateTime(lot.decidedAt)]);
  const recipient = lot.returnRecipient;
  if (recipient) {
    rows.push(
      ['Recipient', recipient.name],
      ['Address', formatAddress(recipient.address)],
      ['Phone', recipient.phone],
      ['E-mail', recipient.email],
    );
  }
  if (lot.disposedAt) rows.push(['Disposed of', formatDateTime(lot.disposedAt)]);
  if (lot.returnedAt) rows.push(['Shipped to you', formatDateTime(lot.returnedAt)]);
  if (lot.returnCarrier) rows.push(['Carrier', lot.returnCarrier]);
  if (lot.returnTrackingNumber) rows.push(['Tracking number', lot.returnTrackingNumber]);
  return (
    <>
      {lot.status === 'DISPOSAL_REQUESTED' && (
        <Text>The warehouse has not recorded the disposal yet.</Text>
      )}
      {lot.status === 'RETURN_REQUESTED' && <Text>The goods have not been shipped yet.</Text>}
      <Facts label="Decision" rows={rows} />
    </>
  );
}

function Reasons({ lot }: { lot: LotDetail }) {
  return (
    <>
      <Title order={3}>Reasons</Title>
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
              <Table.Td>{REJECTION_REASON_LABELS[reason.reasonCode] ?? reason.reasonCode}</Table.Td>
              <Table.Td>{reason.quantity.toLocaleString('en-US')}</Table.Td>
              <Table.Td>
                <Wrap>{reason.note ?? '-'}</Wrap>
              </Table.Td>
            </Table.Tr>
          ))}
        </Table.Tbody>
      </Table>

      <Title order={3}>Photos</Title>
      {lot.attachmentIds.length === 0 ? (
        <Text>This lot has no photos.</Text>
      ) : (
        <AttachmentGallery ids={lot.attachmentIds} label={`Photos of ${lot.lotNumber}`} />
      )}
    </>
  );
}

function Units({ lot }: { lot: LotDetail }) {
  if (lot.units.length === 0) return null;
  return (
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
                    {STATUS_LABELS[unit.status] ?? unit.status}
                  </Badge>
                </Table.Td>
              </Table.Tr>
            ))}
          </Table.Tbody>
        </Table>
      </Table.ScrollContainer>
    </>
  );
}

function LotView({ lotId }: { lotId: string }) {
  const listSearch = (useLocation().state as { listSearch?: string } | null)?.listSearch ?? '';
  const query = useLot(lotId);
  const lot = query.data;
  const back = (
    <Button component={Link} to={`${SELLER_QUARANTINE_PATH}${listSearch}`} variant="default">
      Back to quarantine
    </Button>
  );

  if (!lot) {
    return query.error ? (
      <Stack align="center">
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
          <Title order={2}>Lot {lot.lotNumber}</Title>
          <LotStatusBadge status={lot.status} />
        </Group>
        <Group>
          <Button
            component={Link}
            to={`${SELLER_QUARANTINE_PATH}?status=ALL&productId=${lot.productId}`}
            variant="subtle"
          >
            All lots of this product
          </Button>
          {back}
        </Group>
      </Group>
      {query.error && (
        <Alert color="red" title="Could not refresh the lot" role="alert">
          <Stack gap="xs" align="flex-start">
            {errorMessage(query.error)}
            <Button variant="default" onClick={() => void query.refetch()}>
              Try again
            </Button>
          </Stack>
        </Alert>
      )}
      <Overview lot={lot} />
      <Reasons lot={lot} />
      <Title order={3}>Your decision</Title>
      <Progress lot={lot} />
      <DecisionAction
        lot={lot}
        readFailed={Boolean(query.error)}
        reading={query.isFetching}
        onReload={() => void query.refetch()}
      />
      <Units lot={lot} />
    </Stack>
  );
}

/** UC-INVENTORY-005 (seller detail) with the decision of UC-INVENTORY-006. */
export function LotDetailPage() {
  const { lotId = '' } = useParams();
  if (!UUID.test(lotId)) return <NotFound />;
  return <LotView key={lotId} lotId={lotId} />;
}
