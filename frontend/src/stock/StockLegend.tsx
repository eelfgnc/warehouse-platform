import { List, Text } from '@mantine/core';

const TERMS: [string, string][] = [
  [
    'On hand',
    'goods in the warehouse that can be sold, including those reserved for orders. Goods already picked or in quarantine are not counted.',
  ],
  ['Reserved', 'held for your orders and not picked yet.'],
  ['Available', 'on hand minus reserved: what a new order can use.'],
  [
    'In quarantine',
    'set aside, for example rejected or damaged goods. Not part of on hand or available.',
  ],
];

/** The four totals are easy to confuse (UC-INVENTORY-001 BR-2). */
export function StockLegend() {
  return (
    <List size="sm" c="dimmed" aria-label="What the numbers mean">
      {TERMS.map(([term, meaning]) => (
        <List.Item key={term}>
          <Text span fw={700} inherit>
            {term}
          </Text>
          : {meaning}
        </List.Item>
      ))}
    </List>
  );
}
