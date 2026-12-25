import { Alert, Button, Group, Modal, Stack, Text, Textarea, TextInput } from '@mantine/core';
import { useForm } from '@mantine/form';
import { notifications } from '@mantine/notifications';
import { useEffect, useRef, useState } from 'react';
import { codeOf, isUnconfirmed } from '../api/outcome';
import { applyProblemToForm } from '../api/problemForm';
import { errorMessage } from '../api/problemMessages';
import { formatDate } from '../inbound/labels';
import { isIsoDate } from '../lists/dateRange';
import { useOverlapping, useRecordAbsence } from './absenceApi';
import { daysBetween, isSurelyPast, MAX_SPAN_DAYS, mayCoverToday } from './absenceDates';

const NOTE_MAX = 1000;

interface Values {
  fromDate: string;
  toDate: string;
  note: string;
}

interface RecordAbsenceDialogProps {
  staffMemberId: string;
  name: string;
  /** Only active accounts are given tasks. */
  active: boolean;
  onClose: () => void;
}

const span = (from: string, to: string) => `${formatDate(from)} to ${formatDate(to)}`;

/** UC-WAREHOUSE-018. Mounted while open, so every opening starts empty. */
export function RecordAbsenceDialog({
  staffMemberId,
  name,
  active,
  onClose,
}: RecordAbsenceDialogProps) {
  const record = useRecordAbsence(staffMemberId);
  const [busy, setBusy] = useState(false);
  const [failure, setFailure] = useState<{ error: unknown; messages: string[] }>();
  const [refused, setRefused] = useState<{ from: string; to: string } | null>(null);
  const overlapping = useOverlapping(staffMemberId, refused);
  // the same content is sent again under its key, so it is not recorded twice
  const attempt = useRef({ content: '', key: '' });
  const inFlight = useRef(false);
  const mounted = useRef(false);
  useEffect(() => {
    mounted.current = true;
    return () => {
      mounted.current = false;
    };
  }, []);

  const form = useForm<Values>({
    initialValues: { fromDate: '', toDate: '', note: '' },
    validate: {
      fromDate: (value) => (isIsoDate(value) ? null : 'Enter the first day'),
      toDate: (value, { fromDate }) => {
        if (!isIsoDate(value)) return 'Enter the last day';
        if (!isIsoDate(fromDate)) return null;
        if (value < fromDate) return 'The last day must not be before the first day';
        return daysBetween(fromDate, value) > MAX_SPAN_DAYS
          ? `The last day can be at most ${MAX_SPAN_DAYS} days after the first day`
          : null;
      },
      note: (value) =>
        value.length > NOTE_MAX ? `At most ${NOTE_MAX.toLocaleString('en-US')} characters` : null,
    },
  });

  const submit = async ({ fromDate, toDate, note }: Values) => {
    if (inFlight.current) return;
    inFlight.current = true;
    setBusy(true);
    setFailure(undefined);
    setRefused(null);
    const input = { fromDate, toDate, note: note.trim() || undefined };
    const content = JSON.stringify(input);
    if (attempt.current.content !== content) {
      attempt.current = { content, key: crypto.randomUUID() };
    }
    try {
      await record.mutateAsync({ input, key: attempt.current.key });
      notifications.show({ message: `Absence recorded: ${span(fromDate, toDate)}.` });
      if (mounted.current) onClose();
    } catch (error) {
      if (!isUnconfirmed(error)) attempt.current = { content: '', key: '' };
      if (!mounted.current) {
        notifications.show({
          color: 'red',
          autoClose: false,
          message: `${isUnconfirmed(error) ? 'We could not confirm the absence' : 'The absence was not recorded'} of ${name} (${span(fromDate, toDate)}). Check their absences.`,
        });
      } else if (codeOf(error) === 'ABSENCE_OVERLAPS') {
        const message = errorMessage(error);
        form.setErrors({ fromDate: message, toDate: message });
        setRefused({ from: fromDate, to: toDate });
      } else {
        const messages = applyProblemToForm(form, error, ['fromDate', 'toDate', 'note']);
        if (messages.length > 0) setFailure({ error, messages });
      }
    } finally {
      inFlight.current = false;
      if (mounted.current) setBusy(false);
    }
  };

  const { fromDate, toDate } = form.values;
  const complete = isIsoDate(fromDate) && isIsoDate(toDate) && fromDate <= toDate;

  return (
    <Modal
      opened
      // while the request runs the dialog stays open, so its result is always shown
      onClose={() => {
        if (!busy) onClose();
      }}
      title={`Record an absence of ${name}`}
    >
      <form noValidate onSubmit={(event) => form.onSubmit((values) => void submit(values))(event)}>
        <Stack>
          {failure && (
            <Alert
              color="red"
              role="alert"
              title={
                isUnconfirmed(failure.error)
                  ? 'We could not confirm that the absence was recorded'
                  : 'The absence was not recorded'
              }
            >
              {failure.messages.join(' ')}
              {isUnconfirmed(failure.error) &&
                ' You can send it again: with the same dates and note it is not recorded twice.'}
            </Alert>
          )}
          {refused && overlapping.data && overlapping.data.content.length > 0 && (
            <Alert color="red" role="alert" title="Already recorded">
              {overlapping.data.content.map((a) => (
                <Text key={a.id}>{span(a.fromDate, a.toDate)}</Text>
              ))}
              {overlapping.data.page.totalElements > overlapping.data.content.length && (
                <Text>and more</Text>
              )}
            </Alert>
          )}
          <TextInput type="date" label="First day" required {...form.getInputProps('fromDate')} />
          <TextInput
            type="date"
            label="Last day"
            description="The last day is part of the absence."
            required
            {...form.getInputProps('toDate')}
          />
          <Textarea
            label="Note (optional)"
            description="The person can read it. Do not enter medical details."
            maxLength={NOTE_MAX}
            autosize
            minRows={2}
            {...form.getInputProps('note')}
          />
          {complete && active && mayCoverToday(fromDate, toDate) && (
            <Alert color="yellow" title="Tasks may move now">
              If these dates include today at a warehouse of this person, their tasks there that are
              not started yet are given to someone else, or wait unassigned, as soon as you record
              the absence. Tasks already started stay with them.
            </Alert>
          )}
          {complete && isSurelyPast(toDate) && (
            <Alert color="blue" title="This period is in the past">
              It is kept as a record, changes no tasks and cannot be removed afterwards.
            </Alert>
          )}
          <Group justify="flex-end">
            <Button variant="default" disabled={busy} onClick={onClose}>
              Close
            </Button>
            <Button type="submit" loading={busy}>
              Record absence
            </Button>
          </Group>
        </Stack>
      </form>
    </Modal>
  );
}
