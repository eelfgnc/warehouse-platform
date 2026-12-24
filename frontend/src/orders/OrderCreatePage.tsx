import { Stack, Title } from '@mantine/core';
import { OrderForm } from './OrderForm';

/** UC-FULFILLMENT-001 */
export function OrderCreatePage({ basePath }: { basePath: string }) {
  return (
    <Stack>
      <Title order={2}>New order</Title>
      <OrderForm basePath={basePath} />
    </Stack>
  );
}
