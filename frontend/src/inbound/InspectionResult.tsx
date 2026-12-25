import { Pagination, Stack, Table, Text, Title } from '@mantine/core';
import { useState } from 'react';
import { AttachmentGallery } from '../attachments/AttachmentGallery';
import { OUTCOME_LABELS, REJECTION_REASON_LABELS } from './labels';
import type { ShipmentLine } from './types';

const PAGE_SIZE = 20;

/**
 * UC-INBOUND-006, step 3: why units were rejected and the barcodes of serialized units. The API
 * sends neither before the inspection, so nothing is shown then.
 */
export function InspectionResult({ lines }: { lines: ShipmentLine[] }) {
  const inspected = lines.filter(
    (line) => line.rejections.length > 0 || line.units.length > 0 || line.attachmentIds.length > 0,
  );
  if (inspected.length === 0) return null;
  return (
    <>
      <Title order={3}>Inspection result</Title>
      {inspected.map((line) => (
        <LineResult key={line.id} line={line} />
      ))}
    </>
  );
}

function LineResult({ line }: { line: ShipmentLine }) {
  const title = `Line ${line.lineNo}: ${line.sku} - ${line.productName}`;
  return (
    <Stack gap="xs">
      <Title order={4}>{title}</Title>
      {line.rejections.length > 0 && (
        <Table.ScrollContainer minWidth={480}>
          <Table withTableBorder aria-label={`Rejection reasons, ${title}`}>
            <Table.Thead>
              <Table.Tr>
                <Table.Th w={180}>Reason</Table.Th>
                <Table.Th w={100}>Quantity</Table.Th>
                <Table.Th>Note</Table.Th>
              </Table.Tr>
            </Table.Thead>
            <Table.Tbody>
              {line.rejections.map((rejection) => (
                <Table.Tr key={rejection.reasonCode}>
                  <Table.Td>{REJECTION_REASON_LABELS[rejection.reasonCode]}</Table.Td>
                  <Table.Td>{rejection.quantity.toLocaleString('en-US')}</Table.Td>
                  <Table.Td style={{ whiteSpace: 'pre-wrap', overflowWrap: 'anywhere' }}>
                    {rejection.note || '-'}
                  </Table.Td>
                </Table.Tr>
              ))}
            </Table.Tbody>
          </Table>
        </Table.ScrollContainer>
      )}
      {line.units.length > 0 && <Units title={title} units={line.units} />}
      <AttachmentGallery ids={line.attachmentIds} label={`Photos, ${title}`} />
    </Stack>
  );
}

/** A line can hold 2,000 units, so they are shown in pages; the API sends them in labelling order. */
function Units({ title, units }: { title: string; units: ShipmentLine['units'] }) {
  const [page, setPage] = useState(1);
  const pages = Math.ceil(units.length / PAGE_SIZE);
  const current = Math.min(page, pages);
  return (
    <>
      <Text c="dimmed">
        {units.length.toLocaleString('en-US')} {units.length === 1 ? 'unit' : 'units'}
      </Text>
      <Table.ScrollContainer minWidth={640}>
        <Table withTableBorder aria-label={`Units, ${title}`}>
          <Table.Thead>
            <Table.Tr>
              <Table.Th>Barcode</Table.Th>
              <Table.Th>Serial number</Table.Th>
              <Table.Th>Outcome</Table.Th>
              <Table.Th>Reason</Table.Th>
            </Table.Tr>
          </Table.Thead>
          <Table.Tbody>
            {units.slice((current - 1) * PAGE_SIZE, current * PAGE_SIZE).map((unit) => (
              <Table.Tr key={unit.barcode}>
                <Table.Td ff="monospace">{unit.barcode}</Table.Td>
                <Table.Td>{unit.manufacturerSerial ?? '-'}</Table.Td>
                <Table.Td c={unit.outcome === 'REJECTED' ? 'red' : undefined}>
                  {OUTCOME_LABELS[unit.outcome]}
                </Table.Td>
                <Table.Td>
                  {unit.reasonCode ? REJECTION_REASON_LABELS[unit.reasonCode] : '-'}
                </Table.Td>
              </Table.Tr>
            ))}
          </Table.Tbody>
        </Table>
      </Table.ScrollContainer>
      {pages > 1 && (
        <Pagination
          total={pages}
          value={current}
          onChange={setPage}
          getControlProps={(control) => ({ 'aria-label': `${control} page, ${title}` })}
          getItemProps={(item) => ({ 'aria-label': `Page ${item}, ${title}` })}
        />
      )}
    </>
  );
}
