import { Badge, Group, Stack, Table, Text } from '@mantine/core';
import { receiptFlagLabel } from './labels';
import type { ShipmentPackage } from './types';

interface ShipmentPackagesProps {
  packages: ShipmentPackage[];
  /** Set at receipt; may differ from the number of announced packages (informational). */
  receivedCount?: number;
}

export function ShipmentPackages({ packages, receivedCount }: ShipmentPackagesProps) {
  return (
    <Stack gap="xs">
      {receivedCount !== undefined && (
        <Text>
          Packages received: {receivedCount} (announced: {packages.length})
        </Text>
      )}
      {packages.length === 0 ? (
        <Text c="dimmed">No packages on this shipment yet.</Text>
      ) : (
        <Table.ScrollContainer minWidth={600}>
          <Table withTableBorder aria-label="Packages">
            <Table.Thead>
              <Table.Tr>
                <Table.Th>Package</Table.Th>
                <Table.Th>Carrier</Table.Th>
                <Table.Th>Tracking number</Table.Th>
                <Table.Th>Receipt notes</Table.Th>
              </Table.Tr>
            </Table.Thead>
            <Table.Tbody>
              {packages.map((p) => (
                <Table.Tr key={p.id}>
                  <Table.Td>{p.packageNo}</Table.Td>
                  <Table.Td>{p.carrier || '-'}</Table.Td>
                  <Table.Td>{p.trackingNumber || '-'}</Table.Td>
                  <Table.Td>
                    {p.receiptFlags.length === 0 ? (
                      '-'
                    ) : (
                      <Group gap="xs">
                        {p.receiptFlags.map((flag) => (
                          <Badge key={flag} color="orange">
                            {receiptFlagLabel(flag)}
                          </Badge>
                        ))}
                      </Group>
                    )}
                  </Table.Td>
                </Table.Tr>
              ))}
            </Table.Tbody>
          </Table>
        </Table.ScrollContainer>
      )}
    </Stack>
  );
}
