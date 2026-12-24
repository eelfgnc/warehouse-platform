import { Badge, Group, Table, Text } from '@mantine/core';
import { TRACKING_MODE_LABELS } from '../products/labels';
import type { ShipmentLine } from './types';

const quantity = (value: number | undefined) => value?.toLocaleString('en-US') ?? '-';

/** Expected against received quantity; undefined before receipt or when both match. */
function difference(line: ShipmentLine): string | undefined {
  if (line.receivedQuantity === undefined) return undefined;
  const delta = line.receivedQuantity - line.expectedQuantity;
  if (delta === 0) return undefined;
  return `${Math.abs(delta).toLocaleString('en-US')} ${delta < 0 ? 'short' : 'extra'}`;
}

export function ShipmentLines({ lines }: { lines: ShipmentLine[] }) {
  if (lines.length === 0) return <Text c="dimmed">No products on this shipment yet.</Text>;
  return (
    <Table.ScrollContainer minWidth={760}>
      <Table withTableBorder aria-label="Products">
        <Table.Thead>
          <Table.Tr>
            {[
              'Line',
              'SKU',
              'Product',
              'Tracking',
              'Expected',
              'Received',
              'Accepted',
              'Rejected',
              'Stored',
            ].map((title) => (
              <Table.Th key={title}>{title}</Table.Th>
            ))}
          </Table.Tr>
        </Table.Thead>
        <Table.Tbody>
          {lines.map((line) => {
            const delta = difference(line);
            return (
              <Table.Tr key={line.id} bg={delta ? 'var(--mantine-color-orange-light)' : undefined}>
                <Table.Td>{line.lineNo}</Table.Td>
                <Table.Td>{line.sku}</Table.Td>
                <Table.Td>{line.productName}</Table.Td>
                <Table.Td>{TRACKING_MODE_LABELS[line.trackingMode] ?? line.trackingMode}</Table.Td>
                <Table.Td>{quantity(line.expectedQuantity)}</Table.Td>
                <Table.Td>
                  <Group gap="xs" wrap="nowrap">
                    {quantity(line.receivedQuantity)}
                    {delta && <Badge color="orange">{delta}</Badge>}
                  </Group>
                </Table.Td>
                <Table.Td>{quantity(line.acceptedQuantity)}</Table.Td>
                <Table.Td
                  c={line.rejectedQuantity ? 'red' : undefined}
                  fw={line.rejectedQuantity ? 700 : undefined}
                >
                  {quantity(line.rejectedQuantity)}
                </Table.Td>
                <Table.Td>
                  {/* The API sends 0 from the start; nothing can be stored before the inspection. */}
                  {line.acceptedQuantity === undefined ? '-' : quantity(line.putAwayQuantity)}
                </Table.Td>
              </Table.Tr>
            );
          })}
        </Table.Tbody>
      </Table>
    </Table.ScrollContainer>
  );
}
