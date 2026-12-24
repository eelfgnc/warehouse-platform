import { Table, Text } from '@mantine/core';
import { useProduct } from '../products/api';
import type { PickAllocation, StaffOrder } from './staffTypes';

/** The barcode of the product itself is catalog data, not part of the pick list. */
function ProductBarcode({ productId }: { productId: string }) {
  const product = useProduct(productId);
  if (product.data) return <>{product.data.barcode ?? 'None'}</>;
  return <>{product.error ? 'Could not be loaded' : 'Loading...'}</>;
}

function Units({ units }: { units: PickAllocation['units'] }) {
  if (units.length === 0) return <>-</>;
  return (
    <>
      {units.map((unit) => (
        <Text key={unit.unitId} ff="monospace">
          {unit.barcode}
          {unit.manufacturerSerial && (
            <Text span size="sm" c="dimmed">
              {' '}
              (serial {unit.manufacturerSerial})
            </Text>
          )}
        </Text>
      ))}
    </>
  );
}

/** What to take from where, in the order of the location codes (UC-FULFILLMENT-009). */
export function StaffPickList({ order }: { order: StaffOrder }) {
  const names = new Map(order.lines.map((line) => [line.productId, line.productName]));
  const allocations = [...order.pickList].sort(
    (a, b) =>
      a.locationCode.localeCompare(b.locationCode, 'en', { numeric: true }) ||
      a.sku.localeCompare(b.sku),
  );

  if (allocations.length === 0) {
    return <Text c="dimmed">There is no pick list for this order.</Text>;
  }

  return (
    <Table.ScrollContainer minWidth={640}>
      <Table aria-label="Pick list" withTableBorder verticalSpacing="md">
        <Table.Thead>
          <Table.Tr>
            <Table.Th>Location</Table.Th>
            <Table.Th>Quantity</Table.Th>
            <Table.Th>Product</Table.Th>
            <Table.Th>Product barcode</Table.Th>
            <Table.Th>Unit barcodes</Table.Th>
          </Table.Tr>
        </Table.Thead>
        <Table.Tbody>
          {allocations.map((allocation) => (
            <Table.Tr key={allocation.allocationId}>
              <Table.Td>
                <Text fw={700} size="lg">
                  {allocation.locationCode}
                </Text>
              </Table.Td>
              <Table.Td>
                <Text fw={700} size="lg">
                  {allocation.quantity.toLocaleString('en-US')}
                </Text>
              </Table.Td>
              <Table.Td>
                <Text fw={500}>{allocation.sku}</Text>
                <Text size="sm">{names.get(allocation.productId)}</Text>
              </Table.Td>
              <Table.Td>
                <ProductBarcode productId={allocation.productId} />
              </Table.Td>
              <Table.Td>
                <Units units={allocation.units} />
              </Table.Td>
            </Table.Tr>
          ))}
        </Table.Tbody>
      </Table>
    </Table.ScrollContainer>
  );
}
