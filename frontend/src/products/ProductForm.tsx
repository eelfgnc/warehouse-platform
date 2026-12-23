import {
  Alert,
  Button,
  Group,
  NumberInput,
  Select,
  SimpleGrid,
  Stack,
  Textarea,
  TextInput,
} from '@mantine/core';
import { useForm } from '@mantine/form';
import { useState, type ReactNode } from 'react';
import { Link } from 'react-router-dom';
import { ApiError } from '../api/problem';
import { applyProblemToForm } from '../api/problemForm';
import { errorMessage } from '../api/problemMessages';
import { TRACKING_MODE_OPTIONS } from './labels';
import type { Product, ProductInput, TrackingMode } from './types';

interface FormValues {
  sku: string;
  name: string;
  description: string;
  weightGrams: number | string;
  lengthMm: number | string;
  widthMm: number | string;
  heightMm: number | string;
  trackingMode: TrackingMode | null;
  barcode: string;
}

const FIELDS = [
  'sku',
  'name',
  'description',
  'weightGrams',
  'lengthMm',
  'widthMm',
  'heightMm',
  'trackingMode',
  'barcode',
] as const satisfies readonly (keyof FormValues)[];

/** Domain errors without `errors[]` that belong to one field. */
const FIELD_OF_CODE: Readonly<Record<string, keyof FormValues>> = {
  DUPLICATE_SKU: 'sku',
  TRACKING_MODE_LOCKED: 'trackingMode',
};

const MAX_INT = 2_147_483_647;

const text = (label: string, max: number) => (value: string) => {
  const length = value.trim().length;
  if (length === 0) return `Enter a ${label}`;
  return length > max ? `At most ${max} characters` : null;
};
const positive = (value: number | string) => {
  if (Number(value) > MAX_INT) return `At most ${MAX_INT.toLocaleString('en-US')}`;
  return typeof value === 'number' && Number.isInteger(value) && value >= 1
    ? null
    : 'Enter a whole number of at least 1';
};

interface ProductFormProps {
  /** The product to edit; undefined creates a new one. */
  product?: Product;
  submitLabel: string;
  cancelTo: string;
  /** Rejects with the API error; the form shows it. */
  onSubmit: (input: ProductInput) => Promise<void>;
  /** Shown next to the message when the product was changed by someone else. */
  conflictAction?: ReactNode;
}

export function ProductForm({
  product,
  submitLabel,
  cancelTo,
  onSubmit,
  conflictAction,
}: ProductFormProps) {
  const [formErrors, setFormErrors] = useState<string[]>([]);
  const [conflict, setConflict] = useState(false);
  const form = useForm<FormValues>({
    initialValues: {
      sku: product?.sku ?? '',
      name: product?.name ?? '',
      description: product?.description ?? '',
      weightGrams: product?.weightGrams ?? '',
      lengthMm: product?.lengthMm ?? '',
      widthMm: product?.widthMm ?? '',
      heightMm: product?.heightMm ?? '',
      trackingMode: product?.trackingMode ?? null,
      barcode: product?.barcode ?? '',
    },
    validate: {
      sku: text('SKU', 64),
      name: text('name', 200),
      description: (v) => (v.length > 4000 ? 'At most 4000 characters' : null),
      weightGrams: positive,
      lengthMm: positive,
      widthMm: positive,
      heightMm: positive,
      trackingMode: (v) => (v ? null : 'Select a tracking mode'),
      barcode: (v) =>
        v.trim() === '' || /^(\d{8}|\d{12,14})$/.test(v.trim())
          ? null
          : 'Enter 8, 12, 13 or 14 digits',
    },
  });

  const submit = form.onSubmit(async (values) => {
    setFormErrors([]);
    setConflict(false);
    try {
      await onSubmit({
        sku: values.sku.trim(),
        name: values.name.trim(),
        description: values.description.trim() === '' ? undefined : values.description,
        weightGrams: Number(values.weightGrams),
        lengthMm: Number(values.lengthMm),
        widthMm: Number(values.widthMm),
        heightMm: Number(values.heightMm),
        trackingMode: values.trackingMode as TrackingMode,
        barcode: values.barcode.trim() || undefined,
      });
    } catch (error) {
      const code = error instanceof ApiError ? error.problem?.code : undefined;
      const field = code ? FIELD_OF_CODE[code] : undefined;
      if (field) {
        form.setErrors({ [field]: errorMessage(error) });
      } else {
        setConflict(code === 'CONCURRENT_MODIFICATION');
        setFormErrors(applyProblemToForm(form, error, FIELDS));
      }
    }
  });

  const locked = product?.trackingModeLocked ?? false;
  return (
    <form onSubmit={submit} noValidate>
      <Stack maw={720}>
        {formErrors.length > 0 && (
          <Alert color="red" role="alert" title="The product was not saved">
            <Stack gap="xs" align="flex-start">
              {formErrors.map((message) => (
                <span key={message}>{message}</span>
              ))}
              {conflict && conflictAction}
            </Stack>
          </Alert>
        )}
        <TextInput label="SKU" withAsterisk {...form.getInputProps('sku')} />
        <TextInput label="Name" withAsterisk {...form.getInputProps('name')} />
        <Textarea label="Description" autosize minRows={3} {...form.getInputProps('description')} />
        <SimpleGrid cols={{ base: 1, sm: 2 }}>
          {(
            [
              ['weightGrams', 'Weight (g)'],
              ['lengthMm', 'Length (mm)'],
              ['widthMm', 'Width (mm)'],
              ['heightMm', 'Height (mm)'],
            ] as const
          ).map(([field, label]) => (
            <NumberInput
              key={field}
              label={label}
              withAsterisk
              allowDecimal={false}
              allowNegative={false}
              {...form.getInputProps(field)}
            />
          ))}
        </SimpleGrid>
        <Select
          label="Tracking mode"
          description={
            locked
              ? 'Locked, because the product was part of a submitted inbound shipment.'
              : 'Quantity counts units; Serialized follows every single unit. It is locked with the first submitted inbound shipment.'
          }
          withAsterisk
          disabled={locked}
          allowDeselect={false}
          data={TRACKING_MODE_OPTIONS}
          {...form.getInputProps('trackingMode')}
        />
        <TextInput
          label="Barcode"
          description="Optional manufacturer barcode (GTIN/EAN)"
          inputMode="numeric"
          {...form.getInputProps('barcode')}
        />
        <Group>
          <Button type="submit" loading={form.submitting}>
            {submitLabel}
          </Button>
          <Button component={Link} to={cancelTo} variant="default">
            Cancel
          </Button>
        </Group>
      </Stack>
    </form>
  );
}
