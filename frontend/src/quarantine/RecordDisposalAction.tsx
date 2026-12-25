import { Alert, Button, Group, Modal, Stack, Text, Textarea } from '@mantine/core';
import { useForm } from '@mantine/form';
import { notifications } from '@mantine/notifications';
import { useRef, useState } from 'react';
import { codeOf, isUnconfirmed } from '../api/outcome';
import { applyProblemToForm } from '../api/problemForm';
import { useActionDialog } from '../inbound/useActionDialog';
import { formatDateTime } from '../products/labels';
import { useCanRecordDisposal } from './access';
import { useRecordDisposal } from './api';
import { LOT_STATUS_LABELS, quantityText } from './labels';
import type { LotDetail } from './types';

const MAX_NOTE = 500;
const CHANGED_MESSAGE =
  'This lot was changed in the meantime, possibly by an earlier attempt of yours.';

interface RecordDisposalActionProps {
  /** As last read from the server. */
  lot: LotDetail;
  /** Who recorded the disposal, if one is recorded. */
  disposedBy: string | undefined;
  readFailed: boolean;
  reading: boolean;
  onReload: () => void;
}

/**
 * UC-INVENTORY-007, worker and manager. Stays mounted in every status: an open dialog must survive
 * a change of the status.
 */
export function RecordDisposalAction({
  lot,
  disposedBy,
  readFailed,
  reading,
  onReload,
}: RecordDisposalActionProps) {
  const allowed = useCanRecordDisposal();
  const offered = allowed && lot.status === 'DISPOSAL_REQUESTED';
  const dialog = useActionDialog(lot);
  const record = useRecordDisposal(lot.lotId);
  const [errors, setErrors] = useState<string[]>([]);
  const [unconfirmed, setUnconfirmed] = useState(false);
  // Sending the same again (e.g. after a lost answer) must not count as a second disposal.
  const keys = useRef(new Map<string, string>());
  const form = useForm({
    initialValues: { note: '' },
    validate: {
      note: (value) => (value.trim().length > MAX_NOTE ? `At most ${MAX_NOTE} characters` : null),
    },
  });
  const settled = !record.isPending && !record.isSuccess;
  // the failed attempt, or someone else, has recorded it after all
  const done = settled && lot.status === 'DISPOSED';
  const stale = settled && dialog.stale;

  const confirm = async ({ note }: { note: string }) => {
    setErrors([]);
    const input = { version: dialog.seen.version, note: note.trim() || undefined };
    const content = JSON.stringify(input);
    const key = keys.current.get(content) ?? crypto.randomUUID();
    keys.current.set(content, key);
    try {
      const saved = await record.mutateAsync({ input, key });
      dialog.close();
      form.reset();
      notifications.show({ message: `${saved.lotNumber} was recorded as disposed of.` });
    } catch (error) {
      setUnconfirmed(isUnconfirmed(error));
      const messages = applyProblemToForm(form, error, ['note']);
      setErrors(codeOf(error) === 'CONCURRENT_MODIFICATION' ? [CHANGED_MESSAGE] : messages);
    }
  };

  return (
    <>
      {offered && (
        <Button
          color="red"
          onClick={() => {
            // what was typed is kept: the dialog is also reopened after a conflict
            form.clearErrors();
            record.reset();
            setErrors([]);
            dialog.open();
          }}
        >
          Record disposal
        </Button>
      )}
      <Modal
        opened={dialog.opened}
        onClose={() => {
          if (!record.isPending) dialog.close();
        }}
        title={`Record disposal of ${lot.lotNumber}`}
        closeButtonProps={{ size: 'xl', 'aria-label': 'Close dialog' }}
      >
        <form onSubmit={(event) => form.onSubmit(confirm)(event)} noValidate>
          <Stack>
            {done && (
              <Alert color="blue" role="alert" title="This lot is recorded as disposed of">
                <Stack gap="xs">
                  <span>There is nothing left to record.</span>
                  {lot.disposedAt && (
                    <span>
                      Recorded {formatDateTime(lot.disposedAt)}
                      {disposedBy && ` by ${disposedBy}`}.
                    </span>
                  )}
                  <span>Staff note: {lot.disposalNote ?? 'No note'}</span>
                </Stack>
              </Alert>
            )}
            {!done && errors.length > 0 && (
              <Alert
                color="red"
                role="alert"
                title={
                  unconfirmed
                    ? 'We could not confirm that the disposal was recorded'
                    : 'The disposal was not recorded'
                }
              >
                <Stack gap="xs">
                  {errors.map((message) => (
                    <span key={message}>{message}</span>
                  ))}
                  {unconfirmed && <span>Sending the same again does not record it twice.</span>}
                  {!unconfirmed && !readFailed && (
                    <span>
                      {reading
                        ? 'Reading the lot again...'
                        : `Recorded now: ${LOT_STATUS_LABELS[lot.status] ?? lot.status}.`}
                    </span>
                  )}
                  {readFailed && <span>We could not read the lot again.</span>}
                </Stack>
              </Alert>
            )}
            {!done && readFailed && (
              <Button variant="default" onClick={onReload}>
                Read the lot again
              </Button>
            )}
            {!done && stale && (
              <Alert color="blue" role="alert">
                This lot was changed in the meantime. Close this dialog and check it before you try
                again.
              </Alert>
            )}
            {!done && (
              <>
                <Text>
                  The whole lot is recorded as disposed of: {quantityText(lot.quantity)} of{' '}
                  {lot.sku}. Part of a lot cannot be recorded.
                </Text>
                <Text fw={700}>
                  This is final and cannot be undone. Confirm only when all of the goods are gone.
                </Text>
                <Textarea
                  label="Staff note"
                  description={`Optional, at most ${MAX_NOTE} characters, e.g. how the goods were disposed of. The seller never sees it.`}
                  autosize
                  minRows={3}
                  {...form.getInputProps('note')}
                />
              </>
            )}
            <Group justify="flex-end">
              <Button variant="default" disabled={record.isPending} onClick={dialog.close}>
                {done ? 'Close' : 'Cancel'}
              </Button>
              {!done && (
                <Button
                  type="submit"
                  color="red"
                  disabled={stale || !offered}
                  loading={form.submitting}
                >
                  Confirm disposal
                </Button>
              )}
            </Group>
          </Stack>
        </form>
      </Modal>
    </>
  );
}
