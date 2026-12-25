import { Alert, Button, Group, Modal, Stack, Text } from '@mantine/core';
import { REJECTION_REASON_LABELS } from '../inbound/labels';
import { count } from '../stock-moves/moveValues';
import { Wrap } from '../stock/Wrap';
import { stockProblem, type AdjustmentValues } from './adjustmentValues';
import { AdjustmentSummary } from './AdjustmentSummary';
import { REASON_LABELS } from './labels';
import type { Source } from './types';

interface Props {
  opened: boolean;
  values: AdjustmentValues;
  delta: number;
  /** As last read; it is read again while this is open. */
  source: Source;
  /** As it was when the confirmation was asked for. */
  reviewed: Source;
  photos: number;
  quarantineCode: string | undefined;
  checking: boolean;
  checkFailed: boolean;
  onConfirm: () => void;
  onClose: () => void;
}

/** Stock really changes: everything is shown once more, with the numbers read just now. */
export function ConfirmAdjustment({
  opened,
  values,
  delta,
  source,
  reviewed,
  photos,
  quarantineCode,
  checking,
  checkFailed,
  onConfirm,
  onClose,
}: Props) {
  const { reason, damageReason } = values;
  const changed = source.onHand !== reviewed.onHand || source.reserved !== reviewed.reserved;
  const refused = stockProblem(delta, source);
  const units = `${count(Math.abs(delta))} ${Math.abs(delta) === 1 ? 'unit' : 'units'}`;
  return (
    <Modal opened={opened} onClose={onClose} title="Change the stock?" size="lg">
      <Stack>
        <Wrap>
          <Text fw={700}>
            {reason && REASON_LABELS[reason]}: {source.sku ?? 'Product not known yet'} at{' '}
            {source.locationCode ?? 'this location'}
          </Text>
        </Wrap>
        {changed && (
          <Alert color="orange" role="alert" title="The stock changed in the meantime">
            Check the numbers below before you confirm
            {reason === 'COUNT_CORRECTION' && ': your count may not fit them any more'}.
          </Alert>
        )}
        {checkFailed && (
          <Alert color="orange" role="alert" title="The stock could not be read again">
            The numbers below are the last ones read.
          </Alert>
        )}
        {refused ? (
          <Alert color="red" role="alert" title="This is not possible any more">
            {refused}.
          </Alert>
        ) : (
          <AdjustmentSummary source={source} delta={delta} />
        )}
        {reason === 'DAMAGED' && (
          <Wrap>
            <Text>
              Damage: {damageReason && REJECTION_REASON_LABELS[damageReason]}. {units} go into a new
              quarantine lot at {quarantineCode ?? 'the chosen quarantine location'}
              {photos > 0 ? `, with ${photos} ${photos === 1 ? 'photo' : 'photos'}` : ''}. The
              seller is asked whether to dispose of them or to have them returned.
            </Text>
          </Wrap>
        )}
        <Wrap>
          <Text>Staff note (staff only): {values.note.trim()}</Text>
          <Text>
            {values.sellerNote.trim()
              ? `The seller sees: ${values.sellerNote.trim()}`
              : 'No note for the seller.'}
          </Text>
        </Wrap>
        <Text size="sm">
          An adjustment cannot be edited or deleted. A wrong one is corrected by another one.
        </Text>
        <Group justify="flex-end">
          <Button variant="default" onClick={onClose}>
            Go back
          </Button>
          <Button
            color={delta > 0 ? 'teal' : 'red'}
            loading={checking}
            disabled={refused !== undefined}
            onClick={onConfirm}
          >
            {delta > 0 ? `Add ${units} to stock` : `Remove ${units} from stock`}
          </Button>
        </Group>
      </Stack>
    </Modal>
  );
}
