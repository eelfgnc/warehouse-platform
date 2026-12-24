import { Button, Fieldset, Group, NumberInput, Stack, Text } from '@mantine/core';
import type { UseFormReturnType } from '@mantine/form';
import { PutAwayBarcodes } from './PutAwayBarcodes';
import { accepted, isBlank, newPlacement, remaining, type PutAwayValues } from './putAwayValues';
import { StorageLocationSelect } from './StorageLocationSelect';
import type { StaffShipmentLine } from './types';

interface Props {
  form: UseFormReturnType<PutAwayValues>;
  line: StaffShipmentLine;
  index: number;
  warehouseId: string;
}

/** What is left of one line, and the locations it goes to now. */
export function PutAwayLine({ form, line, index, warehouseId }: Props) {
  const rows = form.getValues().lines[index]?.rows ?? [];
  const legend = `Line ${line.lineNo}: ${line.sku} - ${line.productName}`;
  const left = remaining(line);
  const serialized = line.trackingMode === 'SERIALIZED';
  const path = `lines.${index}.rows`;
  // entries stay visible when someone else placed the rest, so that they can be removed
  const entry = left > 0 || rows.some((row) => !isBlank(row));

  return (
    <Fieldset legend={legend} miw={0}>
      <Stack>
        <Text fw={600}>
          Remaining: {left.toLocaleString('en-US')} (accepted{' '}
          {accepted(line).toLocaleString('en-US')}, put away{' '}
          {line.putAwayQuantity.toLocaleString('en-US')})
        </Text>
        {!entry && <Text>All accepted units are put away.</Text>}
        {entry &&
          rows.map((row, rowIndex) => {
            const name = `location ${rowIndex + 1} of line ${line.lineNo}`;
            const field = `${path}.${rowIndex}`;
            const quantity = form.getInputProps(`${field}.quantity`);
            return (
              <Stack key={row.key} gap="xs" role="group" aria-label={`Location ${rowIndex + 1}`}>
                <Group align="flex-start">
                  <StorageLocationSelect
                    warehouseId={warehouseId}
                    label={`Storage ${name}`}
                    value={row.location}
                    error={form.errors[`${field}.location`]}
                    onChange={(location) => form.setFieldValue(`${field}.location`, location)}
                  />
                  {!serialized && (
                    <NumberInput
                      aria-label={`Quantity for ${name}`}
                      placeholder="Quantity"
                      inputMode="numeric"
                      allowDecimal={false}
                      allowNegative={false}
                      hideControls
                      w={160}
                      {...quantity}
                      onChange={(value: unknown) => {
                        // the sum over the rows may fit now
                        rows.forEach((_, other) =>
                          form.clearFieldError(`${path}.${other}.quantity`),
                        );
                        quantity.onChange(value);
                      }}
                    />
                  )}
                  <Button
                    variant="subtle"
                    color="red"
                    aria-label={`Remove ${name}`}
                    onClick={() => {
                      form.removeListItem(path, rowIndex);
                    }}
                  >
                    Remove
                  </Button>
                </Group>
                {serialized && (
                  <PutAwayBarcodes
                    form={form}
                    line={line}
                    lineIndex={index}
                    rowIndex={rowIndex}
                    name={name}
                  />
                )}
              </Stack>
            );
          })}
        {left > 0 && (
          <Group>
            <Button
              variant="default"
              aria-label={`Add a location to line ${line.lineNo}`}
              onClick={() => form.insertListItem(path, newPlacement())}
            >
              {rows.length === 0 ? 'Add a location' : 'Add another location'}
            </Button>
          </Group>
        )}
      </Stack>
    </Fieldset>
  );
}
