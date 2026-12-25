import { Alert, Button, Fieldset, Group, Stack, Text } from '@mantine/core';
import { useForm } from '@mantine/form';
import { notifications } from '@mantine/notifications';
import { useCallback, useRef, useState } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import { AttachmentUploader } from '../attachments/AttachmentUploader';
import { refusedFiles } from '../attachments/errors';
import { useAttachmentUploads } from '../attachments/useAttachmentUploads';
import { useReloadLocations } from '../locations/api';
import { keepEnter, linesToCheck, useIsMounted } from './formHelpers';
import { InspectionLine } from './InspectionLine';
import {
  emptyInspection,
  hasRejections,
  inspectionProblem,
  inspectionValidation,
  toInspection,
  type InspectionValues,
} from './inspectionValues';
import { codeOf, isUnconfirmed } from '../api/outcome';
import { CHANGED_MESSAGE } from './outcome';
import { QuarantineLocationSelect } from './QuarantineLocationSelect';
import { useInspectShipment } from './staffApi';
import type { StaffShipment } from './types';
import { UnsavedChangesGuard } from '../components/UnsavedChangesGuard';

interface InspectionFormProps {
  /** The shipment the worker is inspecting. */
  shipment: StaffShipment;
  /** As last read from the server. */
  current: StaffShipment;
  detailPath: string;
  onReload: () => void;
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
  const mounted = useIsMounted();
  const photos = useAttachmentUploads({ sellerId: shipment.sellerId });
  // once a confirmation was tried, what still stands in the way of it is shown
  const [tried, setTried] = useState(false);
  const photoProblem = tried ? photos.problem() : undefined;

  const inspectable = current.status === 'RECEIVED';
  const stale = inspectable && current.version !== shipment.version;
  const [initial] = useState(() => JSON.stringify(emptyInspection(shipment)));
  const { getValues } = form;
  const { hasFiles } = photos;
  const hasChanges = useCallback(
    () => inspectable && !saved.current && (hasFiles() || JSON.stringify(getValues()) !== initial),
    [inspectable, getValues, initial, hasFiles],
  );
  const values = form.getValues();
  const toCheck = linesToCheck(form.errors, shipment.lines);

  const save = async (entered: InspectionValues) => {
    if (inFlight.current || saved.current || photos.problem()) return;
    inFlight.current = true;
    setSaving(true);
    setMessages(undefined);
    const input = toInspection(entered, shipment, photos.ids);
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
      const unknown = isUnconfirmed(error);
      setUnconfirmed(unknown);
      // `lines[i].` of a refused file -> the files sent with that line
      const sentAt = (prefix: string) =>
        input.lines[Number(/^lines\[(\d+)\]\.$/.exec(prefix)?.[1])]?.attachmentIds;
      if (unknown) photos.keep(input.lines.flatMap((line) => line.attachmentIds ?? []));
      else photos.markInvalid(refusedFiles(error, sentAt));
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

  return (
    <form
      noValidate
      onSubmit={(event) => {
        setMessages(undefined);
        setTried(true);
        form.onSubmit(save)(event);
      }}
      // Enter must not record the inspection: it can be done only once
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
              <InspectionLine
                key={line.id}
                form={form}
                line={line}
                index={index}
                photos={
                  <AttachmentUploader
                    uploads={photos}
                    group={line.id}
                    label={`Photos of line ${line.lineNo}`}
                    disabled={saving || !inspectable}
                  />
                }
              />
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

        {photoProblem && (
          <Alert color="red" role="alert" title="The photos are not ready">
            {photoProblem}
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
