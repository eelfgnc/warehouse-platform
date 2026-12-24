import { Button, Checkbox, Group, Pagination, Select, Stack, Text, TextInput } from '@mantine/core';
import type { UseFormReturnType } from '@mantine/form';
import { useState } from 'react';
import { chosenReasons, type InspectionValues } from './inspectionValues';
import { REJECTION_REASON_LABELS } from './labels';

const PAGE_SIZE = 20;
const NO_REASON = '';

/** The units of one serialized line, in the order in which they are labelled (TL-31). */
export function UnitEntry({
  form,
  index,
}: {
  form: UseFormReturnType<InspectionValues>;
  index: number;
}) {
  const [page, setPage] = useState(1);
  const line = form.getValues().lines[index];
  if (!line) return null;
  const path = `lines.${index}.units`;
  const pages = Math.ceil(line.units.length / PAGE_SIZE);
  const first = (Math.min(page, pages) - 1) * PAGE_SIZE;
  const reasons = [
    { value: NO_REASON, label: 'No reason' },
    ...chosenReasons(line).map((code) => ({ value: code, label: REJECTION_REASON_LABELS[code] })),
  ];
  const marked = line.units.filter((unit) => unit.rejected).length;
  const invalid = [
    ...new Set(
      Object.keys(form.errors)
        .filter((key) => key.startsWith(`${path}.`) && form.errors[key])
        .map((key) => Number(key.slice(path.length + 1).split('.')[0])),
    ),
  ].sort((a, b) => a - b);
  // the message about the count no longer fits once a unit changes
  const changed = () => form.clearFieldError(path);

  return (
    <Stack gap="sm">
      <Text>
        {line.units.length.toLocaleString('en-US')} units, {marked.toLocaleString('en-US')} marked
        as rejected
      </Text>
      {form.errors[path] && (
        <Text c="red" role="alert">
          {form.errors[path]}
        </Text>
      )}
      {invalid.length > 0 && (
        <Group>
          <Text c="red">Check the marked units.</Text>
          <Button
            variant="default"
            onClick={() => setPage(Math.floor((invalid[0] ?? 0) / PAGE_SIZE) + 1)}
          >
            Show unit {(invalid[0] ?? 0) + 1}
          </Button>
        </Group>
      )}
      {line.units.slice(first, first + PAGE_SIZE).map((unit, offset) => {
        const position = first + offset;
        const name = `Unit ${position + 1}`;
        const rejected = form.getInputProps(`${path}.${position}.rejected`, { type: 'checkbox' });
        return (
          <Group key={position} align="flex-start" role="group" aria-label={name}>
            <Text w={70} mt="sm" fw={600}>
              {name}
            </Text>
            <TextInput
              aria-label={`Serial number of unit ${position + 1}`}
              placeholder="Serial (optional)"
              maxLength={100}
              w={220}
              {...form.getInputProps(`${path}.${position}.manufacturerSerial`)}
            />
            <Checkbox
              aria-label={`Unit ${position + 1} is rejected`}
              label="Rejected"
              {...rejected}
              onChange={(event) => {
                changed();
                rejected.onChange(event);
              }}
            />
            {unit.rejected && (
              <Select
                aria-label={`Reason of unit ${position + 1}`}
                allowDeselect={false}
                data={reasons}
                w={200}
                // empty for a reason that the line no longer counts
                value={unit.reason}
                error={form.errors[`${path}.${position}.reason`]}
                onChange={(value) =>
                  form.setFieldValue(
                    `${path}.${position}.reason`,
                    (value ?? NO_REASON) as typeof unit.reason,
                  )
                }
              />
            )}
          </Group>
        );
      })}
      {pages > 1 && (
        <Pagination
          total={pages}
          value={Math.min(page, pages)}
          onChange={setPage}
          size="xl"
          getControlProps={(control) => ({ 'aria-label': `${control} page` })}
        />
      )}
    </Stack>
  );
}
