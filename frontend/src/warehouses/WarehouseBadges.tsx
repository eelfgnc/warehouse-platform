import { Badge, Group } from '@mantine/core';
import { ProductStatus } from '../products/ProductStatus';
import type { Warehouse } from './api';

export function WarehouseBadges({ warehouse }: { warehouse: Warehouse }) {
  return (
    <Group gap="xs">
      <ProductStatus active={warehouse.active} />
      {warehouse.defaultForInbound && <Badge color="blue">Inbound default</Badge>}
    </Group>
  );
}
