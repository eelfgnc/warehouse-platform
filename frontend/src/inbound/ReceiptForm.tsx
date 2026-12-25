import {
  Alert,
  Badge,
  Button,
  Checkbox,
  Fieldset,
  Group,
  NumberInput,
  Stack,
  Table,
  Text,
  Title,
} from '@mantine/core';
import { useForm } from '@mantine/form';
import { notifications } from '@mantine/notifications';
import { useCallback, useEffect, useRef, useState, type KeyboardEvent } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import { mapProblemErrors } from '../api/problemForm';
import { TRACKING_MODE_LABELS } from '../products/labels';
import { receiptFlagLabel } from './labels';
import { codeOf, isUnconfirmed } from '../api/outcome';
import { CHANGED_MESSAGE } from './outcome';
import {
  emptyReceipt,
  lineDifference,
  receiptValidation,
  toReceipt,
  type ReceiptValues,
} from './receiptValues';
import { SerializedTotal } from './SerializedTotal';
import {
  isTotalRefusal,
  MAX_SHIPMENT_SERIALIZED_UNITS,
  receiptLimitMessage,
  serializedTotal,
} from './serializedUnits';
import { useReceiveShipment } from './staffApi';
import type { PackageFlag, StaffShipment } from './types';
import { UnsavedChangesGuard } from '../components/UnsavedChangesGuard';

const FLAGS: PackageFlag[] = ['NOT_ARRIVED', 'DAMAGED_PACKAGING'];
const FIELDS = ['packagesReceivedCount', 'lines.*.receivedQuantity'];

interface ReceiptFormProps {
  /** The shipment the worker is counting. */
  shipment: StaffShipment;
  /** As last read from the server. */
  current: StaffShipment;
  detailPath: string;
  onReload: () => void;
}

export function ReceiptForm({ shipment, current, detailPath, onReload }: ReceiptFormProps) {
  const navigate = useNavigate();
  const receive = useReceiveShipment(shipment.id);
  const [errors, setErrors] = useState<string[]>([]);
  const [unconfirmed, setUnconfirmed] = useState(false);
  const form = useForm<ReceiptValues>({
    initialValues: emptyReceipt(shipment),
    validate: receiptValidation(shipment),
  });
  // Sending the same counts again (e.g. after a lost answer) must not record a second receipt.
  const keys = useRef(new Map<string, string>());
  // the loading state of the button alone does not stop a second tap while the page is changing
  const inFlight = useRef(false);
  const saved = useRef(false);
  const [saving, setSaving] = useState(false);
  const mounted = useRef(false);
  useEffect(() => {
    mounted.current = true;
    return () => {
      mounted.current = false;
    };
  }, []);

  const receivable = current.status === 'SUBMITTED';
  const stale = receivable && current.version !== shipment.version;
  const [initial] = useState(() => JSON.stringify(emptyReceipt(shipment)));
  const { getValues } = form;
  const hasChanges = useCallback(
    () => receivable && !saved.current && JSON.stringify(getValues()) !== initial,
    [receivable, getValues, initial],
  );
  const values = form.getValues();
  const serializedUnitsOf = (entered: ReceiptValues) =>
    serializedTotal(
      shipment.lines.map((line, index) => ({
        trackingMode: line.trackingMode,
        quantity: entered.lines[index]?.receivedQuantity ?? '',
      })),
    );

  const save = async (entered: ReceiptValues) => {
    if (inFlight.current || saved.current) return;
    const units = serializedUnitsOf(entered);
    if (units > MAX_SHIPMENT_SERIALIZED_UNITS) {
      setUnconfirmed(false);
      setErrors([receiptLimitMessage(units)]);
      return;
    }
    inFlight.current = true;
    setSaving(true);
    setErrors([]);
    const input = toReceipt(entered, shipment.version);
    const content = JSON.stringify(input);
    const key = keys.current.get(content) ?? crypto.randomUUID();
    keys.current.set(content, key);
    try {
      const result = await receive.mutateAsync({ input, key });
      saved.current = true;
      notifications.show({ message: `${result.shipmentNumber} was received.` });
      // whoever has left the page while it was saving stays where they are
      if (mounted.current) void navigate(detailPath, { replace: true });
    } catch (error) {
      setUnconfirmed(isUnconfirmed(error));
      // `lines` has no field of its own here: its message goes to the alert, without the name
      const { fieldErrors, unmapped } = mapProblemErrors(error, [...FIELDS, 'lines']);
      const { lines, ...fields } = fieldErrors;
      form.setErrors(fields);
      const onLines = isTotalRefusal(error) ? receiptLimitMessage(units) : lines;
      const messages = onLines ? [...unmapped, onLines] : unmapped;
      setErrors(codeOf(error) === 'CONCURRENT_MODIFICATION' ? [CHANGED_MESSAGE] : messages);
    } finally {
      inFlight.current = false;
      setSaving(false);
    }
  };

  // Enter in a field must not record the receipt: it can be done only once.
  const keepEnter = (event: KeyboardEvent<HTMLFormElement>) => {
    if (event.key === 'Enter' && event.target instanceof HTMLInputElement) event.preventDefault();
  };

  return (
    <form noValidate onSubmit={(event) => form.onSubmit(save)(event)} onKeyDown={keepEnter}>
      <UnsavedChangesGuard hasChanges={hasChanges} saving={saving} />
      <Stack maw={960}>
        {errors.length > 0 && (
          <Alert
            color="red"
            role="alert"
            title={
              unconfirmed
                ? 'We could not confirm that the receipt was recorded'
                : 'The receipt was not recorded'
            }
          >
            <Stack gap="xs">
              {errors.map((message) => (
                <span key={message}>{message}</span>
              ))}
              {unconfirmed && receivable && (
                <span>Sending the same counts again does not record them twice.</span>
              )}
            </Stack>
          </Alert>
        )}
        {!receivable && !saving && (
          <Alert color="blue" role="alert" title="Nothing to receive">
            <Stack gap="xs" align="flex-start">
              This shipment was received or cancelled already.
              <Button component={Link} to={detailPath} variant="default">
                Open the shipment
              </Button>
            </Stack>
          </Alert>
        )}
        {stale && (
          <Alert color="blue" role="alert" title="The shipment changed">
            <Stack gap="xs" align="flex-start">
              Load it again and enter your counts once more.
              <Button variant="default" onClick={onReload}>
                Load the current shipment
              </Button>
            </Stack>
          </Alert>
        )}

        {/* what is typed during a save would be lost */}
        <Fieldset variant="unstyled" disabled={saving || !receivable} miw={0}>
          <Stack>
            <Title order={3}>Products</Title>
            <Text>
              Count every line and enter 0 if nothing arrived. Products that are not listed are not
              recorded.
            </Text>
            <Table.ScrollContainer minWidth={640}>
              <Table withTableBorder aria-label="Products">
                <Table.Thead>
                  <Table.Tr>
                    <Table.Th>SKU</Table.Th>
                    <Table.Th>Product</Table.Th>
                    <Table.Th>Tracking</Table.Th>
                    <Table.Th>Expected</Table.Th>
                    <Table.Th>Received</Table.Th>
                  </Table.Tr>
                </Table.Thead>
                <Table.Tbody>
                  {shipment.lines.map((line, index) => {
                    const delta = lineDifference(
                      line.expectedQuantity,
                      values.lines[index]?.receivedQuantity ?? '',
                    );
                    return (
                      <Table.Tr key={line.id}>
                        <Table.Td>{line.sku}</Table.Td>
                        <Table.Td>{line.productName}</Table.Td>
                        <Table.Td>
                          {TRACKING_MODE_LABELS[line.trackingMode] ?? line.trackingMode}
                        </Table.Td>
                        <Table.Td>{line.expectedQuantity.toLocaleString('en-US')}</Table.Td>
                        <Table.Td>
                          <Group gap="xs" wrap="nowrap" align="flex-start">
                            <NumberInput
                              aria-label={`Received quantity of ${line.sku}`}
                              inputMode="numeric"
                              allowDecimal={false}
                              allowNegative={false}
                              hideControls
                              w={180}
                              {...form.getInputProps(`lines.${index}.receivedQuantity`)}
                            />
                            {delta && (
                              <Badge color="orange" mt="md">
                                {delta}
                              </Badge>
                            )}
                          </Group>
                        </Table.Td>
                      </Table.Tr>
                    );
                  })}
                </Table.Tbody>
              </Table>
            </Table.ScrollContainer>

            <Title order={3}>Packages</Title>
            <NumberInput
              label="Packages received"
              description={`Announced: ${shipment.packages.length}`}
              inputMode="numeric"
              allowDecimal={false}
              allowNegative={false}
              hideControls
              withAsterisk
              maw={240}
              {...form.getInputProps('packagesReceivedCount')}
            />
            {shipment.packages.map((p, index) => (
              <Checkbox.Group
                key={p.id}
                label={[`Package ${p.packageNo}`, p.carrier, p.trackingNumber]
                  .filter(Boolean)
                  .join(' - ')}
                {...form.getInputProps(`packages.${index}.flags`)}
              >
                <Group>
                  {FLAGS.map((flag) => (
                    <Checkbox key={flag} value={flag} label={receiptFlagLabel(flag)} />
                  ))}
                </Group>
              </Checkbox.Group>
            ))}
          </Stack>
        </Fieldset>

        {shipment.lines.some((line) => line.trackingMode === 'SERIALIZED') && (
          <SerializedTotal total={serializedUnitsOf(values)} overMessage={receiptLimitMessage} />
        )}
        <Text>A receipt can be recorded only once. Check the counts before you confirm.</Text>
        <Group>
          <Button type="submit" loading={saving} disabled={!receivable || stale}>
            Confirm receipt
          </Button>
          <Button component={Link} to={detailPath} variant="default">
            Cancel
          </Button>
        </Group>
      </Stack>
    </form>
  );
}
