import { Table, Title } from '@mantine/core';
import { formatDate } from '../inbound/labels';
import { humanize } from './labels';
import type { TaskSource } from './types';

/** What the task was created from, as warehouse-service knows it (UC-WAREHOUSE-025). */
export function TaskSourceDetails({ source }: { source: TaskSource }) {
  const a = source.attributes;
  const rows: [string, string | undefined][] = [
    ['State', source.status && humanize(source.status)],
    ['Expected arrival', a.expectedArrivalDate && formatDate(a.expectedArrivalDate)],
    ['Packages', a.packageCount?.toLocaleString('en-US')],
    ['Count difference', a.hasDiscrepancy ? 'Yes' : undefined],
    ['Order type', a.orderType && humanize(a.orderType)],
    ['Tracking', a.trackingMode && humanize(a.trackingMode)],
    ['Decision', a.decision && humanize(a.decision)],
    ['Location', a.locationCode],
    ['From shipment', a.sourceShipmentNumber],
  ];
  const shown = rows.filter((row): row is [string, string] => Boolean(row[1]));
  const withLocation = source.lines.some((line) => line.locationCode);
  const withUnits = source.lines.some((line) => line.unitCount !== undefined);

  return (
    <>
      <Title order={3}>Work</Title>
      {shown.length > 0 && (
        <Table variant="vertical" withTableBorder>
          <Table.Tbody>
            {shown.map(([label, value]) => (
              <Table.Tr key={label}>
                <Table.Th w={220}>{label}</Table.Th>
                <Table.Td>{value}</Table.Td>
              </Table.Tr>
            ))}
          </Table.Tbody>
        </Table>
      )}
      {source.lines.length > 0 && (
        <Table withTableBorder striped aria-label="Lines">
          <Table.Thead>
            <Table.Tr>
              <Table.Th>SKU</Table.Th>
              {withLocation && <Table.Th>Location</Table.Th>}
              <Table.Th>Quantity</Table.Th>
              {withUnits && <Table.Th>Units</Table.Th>}
            </Table.Tr>
          </Table.Thead>
          <Table.Tbody>
            {source.lines.map((line, index) => (
              // the same product can be on several locations
              <Table.Tr key={`${line.productId}-${index}`}>
                <Table.Td>{line.sku}</Table.Td>
                {withLocation && <Table.Td>{line.locationCode ?? '-'}</Table.Td>}
                <Table.Td>{line.quantity.toLocaleString('en-US')}</Table.Td>
                {withUnits && <Table.Td>{line.unitCount ?? '-'}</Table.Td>}
              </Table.Tr>
            ))}
          </Table.Tbody>
        </Table>
      )}
    </>
  );
}
