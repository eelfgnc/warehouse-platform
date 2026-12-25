import { Alert, Anchor, Button, Fieldset, Group, Stack, Text } from '@mantine/core';
import { useForm } from '@mantine/form';
import { notifications } from '@mantine/notifications';
import { useCallback, useRef, useState } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import { ApiError } from '../api/problem';
import { useCanMaintainLocations } from '../locations/access';
import { useReloadLocations, useStorageLocations } from '../locations/api';
import { LOCATIONS_PATH } from '../locations/paths';
import { keepEnter, linesToCheck, useIsMounted } from './formHelpers';
import { codeOf, isUnconfirmed } from '../api/outcome';
import { PutAwayLine } from './PutAwayLine';
import {
  accepted,
  emptyPutAway,
  hasEntries,
  putAwayProblem,
  putAwaySizeProblem,
  putAwayValidation,
  remaining,
  toPutAway,
  type PutAwayRequest,
  type PutAwayValues,
} from './putAwayValues';
import classes from './staff.module.css';
import { usePutAway } from './staffApi';
import type { StaffShipment } from './types';
import { UnsavedChangesGuard } from '../components/UnsavedChangesGuard';

type Attempt = PutAwayRequest & { key: string };

interface PutAwayFormProps {
  /** As last read from the server: each put away, also by others, changes what is left. */
  shipment: StaffShipment;
  detailPath: string;
}

/** A warehouse without any storage location cannot take anything. */
function NoStorageLocation({ warehouseId }: { warehouseId: string }) {
  const locations = useStorageLocations(warehouseId, '');
  const canMaintain = useCanMaintainLocations();
  if (locations.data?.page.totalElements !== 0) return null;
  return (
    <Alert color="orange" role="alert" title="No storage location">
      <Stack gap="xs" align="flex-start">
        <Text>This warehouse has no active storage location, so nothing can be put away.</Text>
        {canMaintain ? (
          <Anchor
            component={Link}
            to={`${LOCATIONS_PATH}/new?warehouseId=${warehouseId}`}
            className={classes.rowLink}
          >
            Create a location
          </Anchor>
        ) : (
          <Text>Ask a warehouse manager to create one.</Text>
        )}
        <Button variant="default" onClick={() => void locations.refetch()}>
          Load locations again
        </Button>
      </Stack>
    </Alert>
  );
}

export function PutAwayForm({ shipment, detailPath }: PutAwayFormProps) {
  const navigate = useNavigate();
  const reloadLocations = useReloadLocations();
  const putAway = usePutAway(shipment.id);
  const [messages, setMessages] = useState<string[]>();
  /** Sent without an answer that tells whether it was recorded. */
  const [unconfirmed, setUnconfirmed] = useState<Attempt>();
  const form = useForm<PutAwayValues>({
    initialValues: emptyPutAway(shipment),
    validate: putAwayValidation(shipment),
  });
  // the loading state of the button alone does not stop a second tap
  const inFlight = useRef(false);
  const completed = useRef(false);
  const [saving, setSaving] = useState(false);
  const mounted = useIsMounted();

  const open = shipment.status === 'INSPECTED';
  const { getValues } = form;
  const hasChanges = useCallback(
    () => open && !completed.current && hasEntries(getValues()),
    [open, getValues],
  );
  const toCheck = linesToCheck(form.errors, shipment.lines);
  const locked = saving || unconfirmed !== undefined || !open;

  const startOver = (current: StaffShipment) => {
    setUnconfirmed(undefined);
    setMessages(undefined);
    form.setValues(emptyPutAway(current));
    form.clearErrors();
  };

  const send = async (attempt: Attempt) => {
    if (inFlight.current || completed.current) return;
    inFlight.current = true;
    setSaving(true);
    setMessages(undefined);
    try {
      const result = await putAway.mutateAsync({ input: attempt.input, key: attempt.key });
      const done = result.status === 'COMPLETED';
      completed.current = done;
      notifications.show({
        message: done
          ? `Everything accepted of ${result.shipmentNumber} is put away, so it is completed.`
          : `The put away for ${result.shipmentNumber} was recorded.`,
      });
      // whoever has left the page while it was saving stays where they are
      if (!mounted.current) return;
      if (done) void navigate(detailPath, { replace: true });
      else startOver(result);
    } catch (error) {
      const status = error instanceof ApiError ? error.httpStatus : undefined;
      // a refused sign-in or rate limit says nothing about the attempt before
      const unknown =
        isUnconfirmed(error) || (attempt === unconfirmed && (status === 401 || status === 429));
      setUnconfirmed(unknown ? attempt : undefined);
      const problem = putAwayProblem(error, attempt);
      if (codeOf(error) === 'INVALID_LOCATION') {
        // the location is gone or unusable: choose again from the current ones
        for (const field of Object.keys(problem.fieldErrors)) {
          if (field.endsWith('.location')) form.setFieldValue(field, null);
        }
        reloadLocations();
      }
      form.setErrors(problem.fieldErrors);
      setMessages(problem.messages);
    } finally {
      inFlight.current = false;
      setSaving(false);
    }
  };

  const record = (values: PutAwayValues) => {
    const request = toPutAway(values, shipment);
    if (request.input.items.length === 0) {
      setMessages(['Enter at least one location with what you put there.']);
      return;
    }
    const tooLarge = putAwaySizeProblem(request);
    if (tooLarge) {
      setMessages([tooLarge]);
      return;
    }
    // every new submit is its own put away, also with the same content as the one before
    void send({ ...request, key: crypto.randomUUID() });
  };

  const lines = shipment.lines
    .map((line, index) => ({ line, index }))
    .filter(({ line }) => accepted(line) > 0);
  const left = shipment.lines.reduce((sum, line) => sum + remaining(line), 0);

  return (
    <form
      noValidate
      onSubmit={(event) => {
        setMessages(undefined);
        form.onSubmit(record)(event);
      }}
      onKeyDown={keepEnter}
    >
      <UnsavedChangesGuard hasChanges={hasChanges} saving={saving} subject="this put away" />
      <Stack maw={960}>
        {!open && !saving && (
          <Alert color="blue" role="alert" title="Nothing to put away">
            <Stack gap="xs" align="flex-start">
              {shipment.status === 'COMPLETED'
                ? 'Everything accepted of this shipment is put away.'
                : 'Only an inspected shipment can be put away.'}
              <Button component={Link} to={detailPath} variant="default">
                Open the shipment
              </Button>
            </Stack>
          </Alert>
        )}
        {open && <NoStorageLocation warehouseId={shipment.warehouseId} />}

        {open && (
          <Text role="status">
            {left === 1 ? '1 unit' : `${left.toLocaleString('en-US')} units`} left to put away. You
            can record them in several steps.
          </Text>
        )}

        {/* what is typed during a save would be lost; an unconfirmed attempt is sent unchanged */}
        <Fieldset variant="unstyled" disabled={locked} miw={0}>
          <Stack>
            {lines.map(({ line, index }) => (
              <PutAwayLine
                key={line.id}
                form={form}
                line={line}
                index={index}
                warehouseId={shipment.warehouseId}
              />
            ))}
          </Stack>
        </Fieldset>

        {/* next to the button, where the worker is looking */}
        {open && messages && (
          <Alert
            color="red"
            role="alert"
            title={
              unconfirmed
                ? 'We could not confirm that the put away was recorded'
                : 'The put away was not recorded'
            }
          >
            <Stack gap="xs">
              {messages.map((message) => (
                <span key={message}>{message}</span>
              ))}
              {toCheck && <span>Check {toCheck}.</span>}
              {unconfirmed && (
                <span>
                  Sending it again does not record it twice. If you discard your entries instead,
                  check what is left before you enter anything again.
                </span>
              )}
            </Stack>
          </Alert>
        )}
        {!messages && toCheck && (
          <Alert color="red" role="alert" title="Some entries are missing or do not fit">
            Check {toCheck}.
          </Alert>
        )}

        <Group>
          {unconfirmed && open ? (
            <>
              <Button loading={saving} onClick={() => void send(unconfirmed)}>
                Send again
              </Button>
              <Button variant="default" disabled={saving} onClick={() => startOver(shipment)}>
                Discard my entries
              </Button>
            </>
          ) : (
            <Button type="submit" loading={saving} disabled={!open}>
              Record put away
            </Button>
          )}
          <Button component={Link} to={detailPath} variant="default">
            Back to the shipment
          </Button>
        </Group>
      </Stack>
    </form>
  );
}
