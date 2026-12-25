import { Checkbox, Fieldset, Group, NumberInput, Stack, Text, Textarea } from '@mantine/core';
import type { UseFormReturnType } from '@mantine/form';
import type { ReactNode } from 'react';
import { isSerialized, received, type InspectionValues } from './inspectionValues';
import { REJECTION_REASON_LABELS, REJECTION_REASONS } from './labels';
import { toCount } from './receiptValues';
import type { StaffShipmentLine } from './types';
import { UnitEntry } from './UnitEntry';

const NUMBER = {
  inputMode: 'numeric',
  allowDecimal: false,
  allowNegative: false,
  hideControls: true,
  w: 180,
} as const;

/** The result of one line: quantities, reasons and, for serialized products, the units. */
export function InspectionLine({
  form,
  line,
  index,
  photos,
}: {
  form: UseFormReturnType<InspectionValues>;
  line: StaffShipmentLine;
  index: number;
  /** Where the photos of the line are added. */
  photos?: ReactNode;
}) {
  const values = form.getValues().lines[index];
  const legend = `Line ${line.lineNo}: ${line.sku} - ${line.productName}`;
  const total = received(line);
  if (!values) return null;
  if (total === 0) {
    return (
      <Fieldset legend={legend}>
        <Text>Nothing was received, so there is nothing to inspect.</Text>
      </Fieldset>
    );
  }
  const path = `lines.${index}`;
  const rejected = toCount(values.rejectedQuantity) ?? 0;

  // the messages that compare several fields are outdated once one of them changes
  const input = (name: string, ...outdated: string[]) => {
    const props = form.getInputProps(`${path}.${name}`);
    return {
      ...props,
      onChange: (value: unknown) => {
        outdated.forEach((field) => form.clearFieldError(`${path}.${field}`));
        props.onChange(value);
      },
    };
  };

  return (
    <Fieldset legend={legend} miw={0}>
      <Stack>
        <Text>Received: {total.toLocaleString('en-US')}</Text>
        <Group align="flex-start">
          <NumberInput
            label="Accepted"
            withAsterisk
            {...NUMBER}
            {...input('acceptedQuantity', 'units')}
          />
          <NumberInput
            label="Rejected"
            withAsterisk
            {...NUMBER}
            {...input('rejectedQuantity', 'acceptedQuantity', 'rejections', 'units')}
          />
        </Group>

        {rejected > 0 && (
          <Stack gap="xs" role="group" aria-label="Rejection reasons">
            <Text fw={600}>Why was it rejected?</Text>
            {form.errors[`${path}.rejections`] && (
              <Text c="red" role="alert">
                {form.errors[`${path}.rejections`]}
              </Text>
            )}
            <Group align="flex-start">
              {REJECTION_REASONS.map((code) => (
                <NumberInput
                  key={code}
                  label={REJECTION_REASON_LABELS[code]}
                  {...NUMBER}
                  {...input(`reasons.${code}.quantity`, 'rejections')}
                />
              ))}
            </Group>
            {REJECTION_REASONS.filter((code) => toCount(values.reasons[code].quantity)).map(
              (code) => (
                <Textarea
                  key={code}
                  label={`Note on ${REJECTION_REASON_LABELS[code].toLowerCase()}`}
                  description="The seller sees this note."
                  withAsterisk={code === 'OTHER'}
                  maxLength={1000}
                  autosize
                  {...form.getInputProps(`${path}.reasons.${code}.note`)}
                />
              ),
            )}
          </Stack>
        )}

        {isSerialized(line) && (
          <>
            <Checkbox
              label="Enter serial numbers and outcome per unit"
              {...form.getInputProps(`${path}.enterUnits`, { type: 'checkbox' })}
            />
            {values.enterUnits ? (
              <UnitEntry form={form} index={index} />
            ) : (
              <Text c="dimmed">
                Barcodes are created for the accepted units first, then for the rejected ones.
              </Text>
            )}
          </>
        )}
        {photos}
      </Stack>
    </Fieldset>
  );
}
