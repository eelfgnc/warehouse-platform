import {
  Alert,
  Button,
  Fieldset,
  Group,
  NumberInput,
  Stack,
  Table,
  Text,
  TextInput,
  Title,
} from '@mantine/core';
import { useForm } from '@mantine/form';
import { useCallback, useEffect, useRef, useState, type ReactNode } from 'react';
import { Link } from 'react-router-dom';
import { applyProblemToForm } from '../api/problemForm';
import { TRACKING_MODE_LABELS } from '../products/labels';
import { SerializedTotal } from './SerializedTotal';
import {
  isTotalRefusal,
  MAX_SHIPMENT_SERIALIZED_UNITS,
  serializedTotal,
  splitShipmentMessage,
} from './serializedUnits';
import {
  FIELDS,
  MAX_LINES,
  MAX_PACKAGES,
  newPackage,
  toInput,
  toValues,
  validation,
  type ShipmentValues,
} from './formValues';
import { codeOf, isUnconfirmed } from '../api/outcome';
import { CHANGED_MESSAGE } from './outcome';
import { ProductPicker } from '../components/ProductPicker';
import type { Shipment, ShipmentInput } from './types';
import { UnsavedChangesGuard } from '../components/UnsavedChangesGuard';

const serializedUnitsOf = (lines: ShipmentValues['lines']) =>
  serializedTotal(
    lines.map((line) => ({ trackingMode: line.trackingMode, quantity: line.expectedQuantity })),
  );

/** The draft was changed or moved on elsewhere; only a reload helps. */
const CONFLICTS = ['CONCURRENT_MODIFICATION', 'INVALID_STATE_TRANSITION'];

interface ShipmentFormProps {
  /** The draft to edit; undefined creates a new one. */
  shipment?: Shipment;
  submitLabel: string;
  cancelTo: string;
  /** Rejects with the API error; the form shows it. */
  onSubmit: (input: ShipmentInput) => Promise<Shipment>;
  /**
   * Called after a successful save. `stillOpen` is false when the seller has left the form while it
   * was being saved: then the page they are on must stay.
   */
  onSaved: (saved: Shipment, stillOpen: boolean) => void;
  /** Shown next to the message when the draft was changed by someone else. */
  conflictAction?: ReactNode;
}

export function ShipmentForm({
  shipment,
  submitLabel,
  cancelTo,
  onSubmit,
  onSaved,
  conflictAction,
}: ShipmentFormProps) {
  const [formErrors, setFormErrors] = useState<string[]>([]);
  const [conflict, setConflict] = useState(false);
  const [unconfirmed, setUnconfirmed] = useState(false);
  const form = useForm({ initialValues: toValues(shipment), validate: validation });
  const saved = useRef(false);
  // the loading state of the button alone does not stop a second click while the page is changing
  const inFlight = useRef(false);
  // not form.submitting: that ends with the ignored second click, while the first save still runs
  const [saving, setSaving] = useState(false);
  const [initial] = useState(() => JSON.stringify(toInput(toValues(shipment))));
  const { getValues } = form;
  const hasChanges = useCallback(
    () => !saved.current && JSON.stringify(toInput(getValues())) !== initial,
    [getValues, initial],
  );
  const { lines, packages } = form.getValues();
  const total = serializedUnitsOf(lines);

  const mounted = useRef(false);
  useEffect(() => {
    mounted.current = true;
    return () => {
      mounted.current = false;
    };
  }, []);

  // Disabling the fields during a save takes the focus away; give it back if the form stays.
  const focused = useRef<HTMLElement>(null);
  useEffect(() => {
    if (saving || !focused.current) return;
    if (document.activeElement === document.body) focused.current.focus();
    focused.current = null;
  }, [saving]);

  const save = async (values: ShipmentValues) => {
    if (inFlight.current || saved.current) return;
    const units = serializedUnitsOf(values.lines);
    if (units > MAX_SHIPMENT_SERIALIZED_UNITS) {
      setConflict(false);
      setUnconfirmed(false);
      setFormErrors([splitShipmentMessage(units)]);
      return;
    }
    inFlight.current = true;
    setSaving(true);
    setFormErrors([]);
    setConflict(false);
    focused.current = document.activeElement instanceof HTMLElement ? document.activeElement : null;
    try {
      const result = await onSubmit(toInput(values));
      saved.current = true;
      onSaved(result, mounted.current);
    } catch (error) {
      const code = codeOf(error);
      setConflict(code !== undefined && CONFLICTS.includes(code));
      setUnconfirmed(isUnconfirmed(error));
      let messages = applyProblemToForm(form, error, FIELDS);
      if (isTotalRefusal(error)) {
        // not under the product search: it concerns all lines
        form.clearFieldError('lines');
        messages = [...messages, splitShipmentMessage(units)];
      }
      setFormErrors(code === 'CONCURRENT_MODIFICATION' ? [CHANGED_MESSAGE] : messages);
    } finally {
      inFlight.current = false;
      setSaving(false);
    }
  };

  return (
    <form
      noValidate
      onSubmit={(event) => {
        // a half typed date has an empty value and would silently be saved as "no date"
        const date = event.currentTarget.querySelector<HTMLInputElement>('input[type="date"]');
        if (date?.validity.badInput) {
          event.preventDefault();
          form.setFieldError('expectedArrivalDate', 'Enter a complete date');
          return;
        }
        form.onSubmit(save)(event);
      }}
    >
      <UnsavedChangesGuard hasChanges={hasChanges} saving={saving} />
      <Stack maw={960}>
        {formErrors.length > 0 && (
          <Alert
            color="red"
            role="alert"
            title={
              unconfirmed
                ? 'We could not confirm that the shipment was saved'
                : 'The shipment was not saved'
            }
          >
            <Stack gap="xs" align="flex-start">
              {formErrors.map((message) => (
                <span key={message}>{message}</span>
              ))}
              {unconfirmed && (
                <span>
                  {shipment
                    ? 'Check the shipment before you try again.'
                    : 'Saving again without changing anything does not create a second shipment.'}
                </span>
              )}
              {conflict && conflictAction}
            </Stack>
          </Alert>
        )}

        {/* what is typed during a save would be lost, and row errors would land on other rows */}
        <Fieldset variant="unstyled" disabled={saving} miw={0}>
          <Stack>
            <TextInput
              type="date"
              max="9999-12-31"
              label="Expected arrival date"
              description="Needed to submit the shipment"
              maw={240}
              {...form.getInputProps('expectedArrivalDate')}
            />

            <Title order={3}>Products</Title>
            {lines.length > 0 && (
              <Table.ScrollContainer minWidth={640}>
                <Table withTableBorder aria-label="Products">
                  <Table.Thead>
                    <Table.Tr>
                      <Table.Th>SKU</Table.Th>
                      <Table.Th>Product</Table.Th>
                      <Table.Th>Tracking</Table.Th>
                      <Table.Th>Expected quantity</Table.Th>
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
                        <Table.Td>{TRACKING_MODE_LABELS[line.trackingMode]}</Table.Td>
                        <Table.Td>
                          <NumberInput
                            aria-label={`Expected quantity of ${line.sku}`}
                            allowDecimal={false}
                            allowNegative={false}
                            {...form.getInputProps(`lines.${index}.expectedQuantity`)}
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
                lines.length >= MAX_LINES ? `A shipment can hold ${MAX_LINES} products.` : undefined
              }
              error={form.errors.lines}
              onPick={(product) => {
                form.clearFieldError('lines');
                form.insertListItem('lines', {
                  key: crypto.randomUUID(),
                  productId: product.id,
                  sku: product.sku,
                  productName: product.name,
                  trackingMode: product.trackingMode,
                  expectedQuantity: '',
                });
              }}
            />

            <Title order={3}>Packages</Title>
            {packages.map((p, index) => (
              <Group key={p.key} align="flex-start" wrap="wrap">
                <Text w={90} pt={28}>
                  Package {index + 1}
                </Text>
                <TextInput
                  label="Carrier"
                  aria-label={`Carrier of package ${index + 1}`}
                  {...form.getInputProps(`packages.${index}.carrier`)}
                />
                <TextInput
                  label="Tracking number"
                  aria-label={`Tracking number of package ${index + 1}`}
                  {...form.getInputProps(`packages.${index}.trackingNumber`)}
                />
                <Button
                  mt={24}
                  variant="subtle"
                  color="red"
                  aria-label={`Remove package ${index + 1}`}
                  onClick={() => form.removeListItem('packages', index)}
                >
                  Remove
                </Button>
              </Group>
            ))}
            {form.errors.packages && (
              <Text c="red" size="sm">
                {form.errors.packages}
              </Text>
            )}
            <Group>
              <Button
                variant="default"
                disabled={packages.length >= MAX_PACKAGES}
                onClick={() => {
                  form.clearFieldError('packages');
                  form.insertListItem('packages', newPackage());
                }}
              >
                Add package
              </Button>
              {packages.length >= MAX_PACKAGES && (
                <Text c="dimmed" size="sm">
                  A shipment can hold {MAX_PACKAGES} packages.
                </Text>
              )}
            </Group>
          </Stack>
        </Fieldset>

        {lines.some((line) => line.trackingMode === 'SERIALIZED') && (
          <SerializedTotal total={total} overMessage={splitShipmentMessage} />
        )}

        <Group>
          <Button type="submit" loading={saving}>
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
