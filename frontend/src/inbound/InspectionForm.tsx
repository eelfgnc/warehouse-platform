import { Alert, Button, Fieldset, Group, Stack, Text } from '@mantine/core';
import { useForm } from '@mantine/form';
import { notifications } from '@mantine/notifications';
import { useCallback, useEffect, useRef, useState, type KeyboardEvent } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import { useReloadLocations } from '../locations/api';
import { InspectionLine } from './InspectionLine';
import {
  emptyInspection,
  hasRejections,
  inspectionProblem,
  inspectionValidation,
  toInspection,
  type InspectionValues,
} from './inspectionValues';
import { CHANGED_MESSAGE, codeOf, isUnconfirmed } from './outcome';
import { QuarantineLocationSelect } from './QuarantineLocationSelect';
import { useInspectShipment } from './staffApi';
import type { StaffShipment } from './types';
import { UnsavedChangesGuard } from './UnsavedChangesGuard';

interface InspectionFormProps {
  /** The shipment the worker is inspecting. */
  shipment: StaffShipment;
  /** As last read from the server. */
  current: StaffShipment;
  detailPath: string;
  onReload: () => void;
}

/** The lines that have a message, for a summary next to the button: the form can be long. */
function linesToCheck(errors: Record<string, unknown>, shipment: StaffShipment): string {
  const indexes = new Set(
    Object.keys(errors)
      .filter((key) => errors[key])
      .map((key) => /^lines\.(\d+)\./.exec(key)?.[1])
      .filter((index) => index !== undefined),
  );
  return shipment.lines
    .filter((_, index) => indexes.has(String(index)))
    .map((line) => `line ${line.lineNo} (${line.sku})`)
    .join(', ');
}

export function InspectionForm({ shipment, current, detailPath, onReload }: InspectionFormProps) {
  const navigate = useNavigate();
  const reloadLocations = useReloadLocations();
  const inspect = useInspectShipment(shipment.id);
  const [messages, setMessages] = useState<string[]>();
  const [unconfirmed, setUnconfirmed] = useState(false);
  const form = useForm<InspectionValues>({
    initialValues: emptyInspection(shipment),
    validate: inspectionValidation(shipment),
  });
  // Sending the same result again (e.g. after a lost answer) must return the same barcodes (BR-8).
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

  const inspectable = current.status === 'RECEIVED';
  const stale = inspectable && current.version !== shipment.version;
  const [initial] = useState(() => JSON.stringify(emptyInspection(shipment)));
  const { getValues } = form;
  const hasChanges = useCallback(
    () => inspectable && !saved.current && JSON.stringify(getValues()) !== initial,
    [inspectable, getValues, initial],
  );
  const values = form.getValues();
  const toCheck = linesToCheck(form.errors, shipment);

  const save = async (entered: InspectionValues) => {
    if (inFlight.current || saved.current) return;
    inFlight.current = true;
    setSaving(true);
    setMessages(undefined);
    const input = toInspection(entered, shipment);
    const content = JSON.stringify(input);
    const key = keys.current.get(content) ?? crypto.randomUUID();
    keys.current.set(content, key);
    try {
      const result = await inspect.mutateAsync({ input, key });
      saved.current = true;
      notifications.show({
        message:
          result.status === 'COMPLETED'
            ? `${result.shipmentNumber} was inspected. Nothing was accepted, so it is completed.`
            : `${result.shipmentNumber} was inspected.`,
      });
      const labels = result.lines.some((line) => line.units.length > 0);
      // whoever has left the page while it was saving stays where they are
      if (mounted.current) {
        void navigate(labels ? `${detailPath}/barcodes` : detailPath, { replace: true });
      }
    } catch (error) {
      setUnconfirmed(isUnconfirmed(error));
      const problem = inspectionProblem(error, input);
      form.setErrors(problem.fieldErrors);
      setMessages(
        codeOf(error) === 'CONCURRENT_MODIFICATION' ? [CHANGED_MESSAGE] : problem.messages,
      );
      if (codeOf(error) === 'INVALID_LOCATION') {
        // the location is gone or unusable: choose again from the current ones
        form.setValues({ quarantineLocationId: null });
        form.setFieldError('quarantineLocationId', problem.fieldErrors.quarantineLocationId);
        reloadLocations();
      }
    } finally {
      inFlight.current = false;
      setSaving(false);
    }
  };

  // Enter (also sent by barcode scanners) must not record the inspection: it can be done only once.
  const keepEnter = (event: KeyboardEvent<HTMLFormElement>) => {
    if (event.key === 'Enter' && event.target instanceof HTMLInputElement) event.preventDefault();
  };

  return (
    <form
      noValidate
      onSubmit={(event) => {
        setMessages(undefined);
        form.onSubmit(save)(event);
      }}
      onKeyDown={keepEnter}
    >
      <UnsavedChangesGuard hasChanges={hasChanges} saving={saving} />
      <Stack maw={960}>
        {!inspectable && !saving && (
          <Alert color="blue" role="alert" title="Nothing to inspect">
            <Stack gap="xs" align="flex-start">
              Only a received shipment can be inspected, and only once.
              <Button component={Link} to={detailPath} variant="default">
                Open the shipment
              </Button>
            </Stack>
          </Alert>
        )}
        {stale && (
          <Alert color="blue" role="alert" title="The shipment changed">
            <Stack gap="xs" align="flex-start">
              Load it again and enter your results once more.
              <Button variant="default" onClick={onReload}>
                Load the current shipment
              </Button>
            </Stack>
          </Alert>
        )}

        {/* what is typed during a save would be lost */}
        <Fieldset variant="unstyled" disabled={saving || !inspectable} miw={0}>
          <Stack>
            <Text>Inspect every received unit: each line needs a result.</Text>
            {shipment.lines.map((line, index) => (
              <InspectionLine key={line.id} form={form} line={line} index={index} />
            ))}
            {hasRejections(values) && (
              <QuarantineLocationSelect
                warehouseId={shipment.warehouseId}
                value={values.quarantineLocationId}
                onChange={(value) => form.setFieldValue('quarantineLocationId', value)}
                error={form.errors.quarantineLocationId}
              />
            )}
          </Stack>
        </Fieldset>

        {/* next to the button, where the worker is looking */}
        {messages && (
          <Alert
            color="red"
            role="alert"
            title={
              unconfirmed
                ? 'We could not confirm that the inspection was recorded'
                : 'The inspection was not recorded'
            }
          >
            <Stack gap="xs">
              {messages.map((message) => (
                <span key={message}>{message}</span>
              ))}
              {toCheck && <span>Check {toCheck}.</span>}
              {unconfirmed && inspectable && (
                <span>Sending the same results again does not record them twice.</span>
              )}
            </Stack>
          </Alert>
        )}
        {!messages && toCheck && (
          <Alert color="red" role="alert" title="Some entries are missing or do not fit">
            Check {toCheck}.
          </Alert>
        )}

        <Text>An inspection can be recorded only once. Check the results before you confirm.</Text>
        <Group>
          <Button type="submit" loading={saving} disabled={!inspectable || stale}>
            Confirm inspection
          </Button>
          <Button component={Link} to={detailPath} variant="default">
            Cancel
          </Button>
        </Group>
      </Stack>
    </form>
  );
}
