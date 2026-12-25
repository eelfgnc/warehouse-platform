import { Alert, Button, Group, Modal, Radio, Stack, Text } from '@mantine/core';
import { useForm } from '@mantine/form';
import { notifications } from '@mantine/notifications';
import { useCallback, useRef, useState } from 'react';
import { formatAddress } from '../address/address';
import { codeOf, isUnconfirmed } from '../api/outcome';
import { applyProblemToForm } from '../api/problemForm';
import { UnsavedChangesGuard } from '../components/UnsavedChangesGuard';
import { useActionDialog } from '../inbound/useActionDialog';
import { useDecideLot } from './api';
import { DECISION_LABELS, LOT_STATUS_LABELS, quantityText } from './labels';
import { emptyValues, FIELDS, toInput, validation, type DecisionValues } from './recipientValues';
import { ReturnRecipientFields } from './ReturnRecipientFields';
import type { LotDecision, LotDetail } from './types';
import type { Prefill } from './useRecipientPrefill';

const CHANGED_MESSAGE =
  'This lot was changed in the meantime, possibly by an earlier attempt of yours. Everything you entered is kept.';

interface DecisionActionProps {
  /** As last read from the server. */
  lot: LotDetail;
  readFailed: boolean;
  reading: boolean;
  onReload: () => void;
}

/** What the seller was answered, or finds recorded after a lost answer or another tab. */
function Recorded({ lot }: { lot: LotDetail }) {
  return (
    <Alert color="blue" role="alert" title="A decision is already recorded for this lot">
      <Stack gap="xs">
        {lot.decision && <span>Decision: {DECISION_LABELS[lot.decision] ?? lot.decision}.</span>}
        <span>Status: {LOT_STATUS_LABELS[lot.status] ?? lot.status}.</span>
        {lot.returnRecipient && (
          <span>
            Recipient: {lot.returnRecipient.name}, {formatAddress(lot.returnRecipient.address)}
          </span>
        )}
        <span>It cannot be changed.</span>
      </Stack>
    </Alert>
  );
}

/**
 * UC-INVENTORY-006: the one, final decision on a lot. Stays mounted in every status: an open dialog
 * must survive a change of the status, and typed entries a closed dialog.
 */
export function DecisionAction({ lot, readFailed, reading, onReload }: DecisionActionProps) {
  const offered = lot.status === 'AWAITING_DECISION';
  const dialog = useActionDialog(lot);
  const record = useDecideLot(lot.lotId);
  const [errors, setErrors] = useState<string[]>([]);
  const [unconfirmed, setUnconfirmed] = useState(false);
  // Sending the same again (e.g. after a lost answer) must not count as a second decision.
  const keys = useRef(new Map<string, string>());
  const inFlight = useRef(false);
  const form = useForm<DecisionValues>({ initialValues: emptyValues(), validate: validation });
  const prefill = useRef<Prefill>({
    baseline: emptyValues().returnRecipient,
    profileDone: false,
    emailDone: false,
  });
  const { getValues } = form;
  const hasChanges = useCallback(
    () =>
      offered &&
      JSON.stringify(getValues().returnRecipient) !== JSON.stringify(prefill.current.baseline),
    [offered, getValues],
  );

  const settled = !record.isPending && !record.isSuccess;
  const done = settled && !offered;
  const stale = settled && offered && dialog.stale;
  const decision = form.getValues().decision;

  const confirm = async (values: DecisionValues) => {
    if (inFlight.current || !values.decision) return;
    inFlight.current = true;
    setErrors([]);
    const input = toInput({ ...values, decision: values.decision }, dialog.seen.version);
    const content = JSON.stringify(input);
    const key = keys.current.get(content) ?? crypto.randomUUID();
    keys.current.set(content, key);
    try {
      const saved = await record.mutateAsync({ input, key });
      dialog.close();
      notifications.show({ message: `Your decision for ${saved.lotNumber} was recorded.` });
    } catch (error) {
      setUnconfirmed(isUnconfirmed(error));
      const messages = applyProblemToForm(form, error, FIELDS);
      setErrors(codeOf(error) === 'CONCURRENT_MODIFICATION' ? [CHANGED_MESSAGE] : messages);
    } finally {
      inFlight.current = false;
    }
  };

  const open = () => {
    // what was typed is kept: the dialog is also reopened after a conflict
    form.clearErrors();
    record.reset();
    setErrors([]);
    dialog.open();
  };

  const units = `${quantityText(lot.quantity)} of ${lot.sku}`;

  return (
    <>
      {offered && (
        <Button onClick={open} style={{ alignSelf: 'flex-start' }}>
          Decide what happens
        </Button>
      )}
      <Modal
        opened={dialog.opened}
        onClose={() => {
          if (!record.isPending) dialog.close();
        }}
        title={`Decide on ${lot.lotNumber}`}
        size="lg"
        closeButtonProps={{ 'aria-label': 'Close dialog' }}
      >
        <form onSubmit={(event) => form.onSubmit(confirm)(event)} noValidate>
          <Stack>
            {done && <Recorded lot={lot} />}
            {!done && errors.length > 0 && (
              <Alert
                color="red"
                role="alert"
                title={
                  unconfirmed
                    ? 'We could not confirm that your decision was recorded'
                    : 'Your decision was not recorded'
                }
              >
                <Stack gap="xs">
                  {errors.map((message) => (
                    <span key={message}>{message}</span>
                  ))}
                  {unconfirmed && <span>Sending the same again does not record it twice.</span>}
                  {readFailed && <span>We could not read the lot again.</span>}
                </Stack>
              </Alert>
            )}
            {!done && readFailed && (
              <Button variant="default" loading={reading} onClick={onReload}>
                Read the lot again
              </Button>
            )}
            {stale && (
              <Alert color="blue" role="alert">
                This lot was changed in the meantime. Close this dialog and check it before you
                decide.
              </Alert>
            )}
            {!done && (
              <>
                <Text>
                  Your decision applies to the whole lot: {units}. Part of a lot cannot be treated
                  differently.
                </Text>
                <Radio.Group
                  label="What should happen to the goods?"
                  withAsterisk
                  {...form.getInputProps('decision')}
                  onChange={(value) => {
                    form.setFieldValue('decision', value as LotDecision);
                    form.clearErrors();
                    setErrors([]);
                  }}
                >
                  <Stack gap="sm" mt="xs">
                    <Radio
                      value="DISPOSE"
                      label={DECISION_LABELS.DISPOSE}
                      description="The warehouse disposes of them. You do not get them back."
                      disabled={record.isPending}
                    />
                    <Radio
                      value="RETURN_TO_SELLER"
                      label={DECISION_LABELS.RETURN_TO_SELLER}
                      description="The warehouse ships them to the recipient you enter. A return order (RS-) appears under Orders."
                      disabled={record.isPending}
                    />
                  </Stack>
                </Radio.Group>
                {decision === 'RETURN_TO_SELLER' && (
                  <ReturnRecipientFields form={form} prefillRef={prefill} />
                )}
                <Text fw={700}>This decision is final. It cannot be changed or withdrawn.</Text>
              </>
            )}
            <Group justify="flex-end">
              <Button variant="default" disabled={record.isPending} onClick={dialog.close}>
                {done ? 'Close' : 'Cancel'}
              </Button>
              {!done && (
                <Button
                  type="submit"
                  color={decision === 'DISPOSE' ? 'red' : undefined}
                  disabled={stale}
                  loading={record.isPending}
                >
                  {decision === 'DISPOSE' && `Dispose of ${quantityText(lot.quantity)}`}
                  {decision === 'RETURN_TO_SELLER' && `Return ${quantityText(lot.quantity)}`}
                  {!decision && 'Confirm decision'}
                </Button>
              )}
            </Group>
          </Stack>
        </form>
      </Modal>
      {/* after the dialog, so that its question lies on top of it */}
      <UnsavedChangesGuard
        hasChanges={hasChanges}
        saving={record.isPending}
        subject="the return recipient"
      />
    </>
  );
}
