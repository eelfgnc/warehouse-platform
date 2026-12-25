import { Alert, Table, Text } from '@mantine/core';
import { count } from '../stock-moves/moveValues';
import { changeText } from './labels';
import type { Source } from './types';

/** What the stock at the location will be: increase and decrease differ in words, sign and colour. */
export function AdjustmentSummary({ source, delta }: { source: Source; delta: number }) {
  const up = delta > 0;
  const rows: [string, number, number][] = [
    ['On hand', source.onHand, source.onHand + delta],
    ['Reserved', source.reserved, source.reserved],
    ['Available', source.available, source.available + delta],
  ];
  return (
    <div role="group" aria-label="Result">
      <Alert
        color={up ? 'teal' : 'red'}
        title={`Stock goes ${up ? 'UP' : 'DOWN'}: ${changeText(delta)}`}
        role="status"
      >
        <Table maw={420}>
          <Table.Thead>
            <Table.Tr>
              <Table.Th>At {source.locationCode ?? 'this location'}</Table.Th>
              <Table.Th ta="right">Now</Table.Th>
              <Table.Th ta="right">After</Table.Th>
            </Table.Tr>
          </Table.Thead>
          <Table.Tbody>
            {rows.map(([name, before, after]) => (
              <Table.Tr key={name}>
                <Table.Th>{name}</Table.Th>
                <Table.Td ta="right">{count(before)}</Table.Td>
                <Table.Td ta="right">
                  <Text span inherit fw={700}>
                    {count(after)}
                  </Text>
                </Table.Td>
              </Table.Tr>
            ))}
          </Table.Tbody>
        </Table>
      </Alert>
    </div>
  );
}
