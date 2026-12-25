import { Button, NumberInput, Table, Text } from '@mantine/core';
import type { UseFormReturnType } from '@mantine/form';
import { ProductPicker } from '../components/ProductPicker';
import { MAX_LINES, type OrderValues } from './formValues';

/** The lines of a new order: one per product (BR-4), only own active products (BR-5). */
export function OrderLinesInput({ form }: { form: UseFormReturnType<OrderValues> }) {
  const { lines } = form.getValues();
  return (
    <>
      {lines.length > 0 && (
        <Table.ScrollContainer minWidth={520}>
          <Table withTableBorder aria-label="Products">
            <Table.Thead>
              <Table.Tr>
                <Table.Th>SKU</Table.Th>
                <Table.Th>Product</Table.Th>
                <Table.Th>Quantity</Table.Th>
                <Table.Th aria-label="Actions" />
              </Table.Tr>
            </Table.Thead>
            <Table.Tbody>
              {lines.map((line, index) => (
                <Table.Tr key={line.key}>
                  <Table.Td>{line.sku}</Table.Td>
                  <Table.Td>
                    {line.productName}
                    {form.errors[`lines.${index}.productId`] && (
                      <Text c="red" size="sm">
                        {form.errors[`lines.${index}.productId`]}
                      </Text>
                    )}
                  </Table.Td>
                  <Table.Td>
                    <NumberInput
                      aria-label={`Quantity of ${line.sku}`}
                      allowDecimal={false}
                      allowNegative={false}
                      {...form.getInputProps(`lines.${index}.quantity`)}
                    />
                  </Table.Td>
                  <Table.Td>
                    <Button
                      variant="subtle"
                      color="red"
                      aria-label={`Remove ${line.sku}`}
                      onClick={() => form.removeListItem('lines', index)}
                    >
                      Remove
                    </Button>
                  </Table.Td>
                </Table.Tr>
              ))}
            </Table.Tbody>
          </Table>
        </Table.ScrollContainer>
      )}
      <ProductPicker
        chosen={new Set(lines.map((line) => line.productId))}
        disabledReason={
          lines.length >= MAX_LINES ? `An order can hold ${MAX_LINES} products.` : undefined
        }
        error={form.errors.lines}
        onPick={(product) => {
          form.clearFieldError('lines');
          form.insertListItem('lines', {
            key: crypto.randomUUID(),
            productId: product.id,
            sku: product.sku,
            productName: product.name,
            quantity: '',
          });
        }}
      />
    </>
  );
}
