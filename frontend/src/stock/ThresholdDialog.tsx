import { Alert, Button, Group, Modal, NumberInput, Stack, Text } from '@mantine/core';
import { useForm } from '@mantine/form';
import { notifications } from '@mantine/notifications';
import { useState } from 'react';
import { codeOf, isUnconfirmed } from '../api/outcome';
import { ApiError } from '../api/problem';
import { applyProblemToForm } from '../api/problemForm';
import { errorMessage } from '../api/problemMessages';
import { ErrorState } from '../components/ErrorState';
import { LoadingState } from '../components/LoadingState';
import { useRemoveThreshold, useSaveThreshold, useThreshold } from './api';
import type { StockSummary, StoredThreshold } from './types';

/** The largest number the API takes. */
const MAX_THRESHOLD = 2_147_483_647;

const count = (value: number) => value.toLocaleString('en-US');
const describe = (stored: StoredThreshold | null) =>
  stored ? count(stored.threshold) : 'not set (removed)';

interface Notice {
  title: string;
  messages: string[];
}

interface FormProps {
  product: StockSummary;
  stored: StoredThreshold | null;
  /** Reads the threshold again; undefined when that failed. */
  reread: () => Promise<{ stored: StoredThreshold | null } | undefined>;
  onBusy: (busy: boolean) => void;
  onClose: () => void;
}

/** A version is missing: a threshold was set from elsewhere since this one was found to have none. */
const versionMissing = (error: unknown) =>
  error instanceof ApiError && (error.problem?.errors ?? []).some((e) => e.field === 'version');

function ThresholdForm({ product, stored, reread, onBusy, onClose }: FormProps) {
  const save = useSaveThreshold(product.productId);
  const remove = useRemoveThreshold(product.productId);
  const [notice, setNotice] = useState<Notice>();
  const [busy, setBusy] = useState<'save' | 'remove'>();
  const form = useForm<{ threshold: number | string }>({
    initialValues: { threshold: stored?.threshold ?? '' },
    validate: {
      threshold: (value) => {
        const number = Number(value);
        if (value === '' || !Number.isInteger(number) || number < 1) {
          return 'Enter a whole number, 1 or more';
        }
        return number > MAX_THRESHOLD ? `At most ${count(MAX_THRESHOLD)}` : null;
      },
    },
  });

  const start = (action: 'save' | 'remove') => {
    setNotice(undefined);
    setBusy(action);
    onBusy(true);
  };
  const stop = () => {
    setBusy(undefined);
    onBusy(false);
  };
  const finish = (message: string) => {
    stop();
    notifications.show({ message });
    onClose();
  };
  const saved = (low: boolean) =>
    finish(
      `Low-stock threshold of ${product.sku} saved.${low ? ' The product is low on stock.' : ''}`,
    );

  const submit = form.onSubmit(async (values) => {
    const threshold = Number(values.threshold);
    start('save');
    try {
      const result = await save.mutateAsync({ threshold, version: stored?.version });
      saved(result.alertState === 'LOW');
    } catch (error) {
      const changed = codeOf(error) === 'CONCURRENT_MODIFICATION' || versionMissing(error);
      if (!changed && !isUnconfirmed(error)) {
        const messages = applyProblemToForm(form, error, ['threshold']);
        if (messages.length > 0) setNotice({ title: 'The threshold was not saved', messages });
        stop();
        return;
      }
      // the answer may be lost, or the version old: what is stored now tells which
      const now = await reread();
      if (now?.stored?.threshold === threshold) {
        saved(now.stored.lowStock);
        return;
      }
      setNotice(
        changed
          ? {
              title: 'The threshold was changed somewhere else',
              messages: now
                ? [`It is now ${describe(now.stored)}. Save again to replace it with your number.`]
                : ['We could not read the new value. Close this dialog and open it again.'],
            }
          : {
              title: 'We could not confirm that the threshold was saved',
              messages: [
                errorMessage(error),
                now
                  ? `The threshold is currently ${now.stored ? count(now.stored.threshold) : 'not set'}. You can save again.`
                  : 'Check the stock list before you try again.',
              ],
            },
      );
      stop();
    }
  });

  const removed = () => finish(`Low-stock threshold of ${product.sku} removed.`);

  const discard = async () => {
    start('remove');
    form.clearErrors();
    try {
      await remove.mutateAsync();
      removed();
    } catch (error) {
      const gone = codeOf(error) === 'RESOURCE_NOT_FOUND';
      if (gone || isUnconfirmed(error)) {
        const now = await reread();
        if (now && !now.stored) {
          removed();
          return;
        }
        setNotice({
          title: 'We could not confirm that the threshold was removed',
          messages: [errorMessage(error), 'Check the stock list before you try again.'],
        });
      } else {
        setNotice({ title: 'The threshold was not removed', messages: [errorMessage(error)] });
      }
      stop();
    }
  };

  return (
    <form onSubmit={submit} noValidate>
      <Stack>
        {notice && (
          <Alert color="red" role="alert" title={notice.title}>
            <Stack gap="xs">
              {notice.messages.map((message) => (
                <span key={message}>{message}</span>
              ))}
            </Stack>
          </Alert>
        )}
        <Text size="sm">
          Available now, over all warehouses: {count(product.available)}.{' '}
          {stored ? `Current threshold: ${count(stored.threshold)}.` : 'No threshold is set.'}
        </Text>
        <NumberInput
          label="Low-stock threshold"
          description="You are alerted when the available stock falls below this number."
          allowDecimal={false}
          allowNegative={false}
          hideControls
          data-autofocus
          {...form.getInputProps('threshold')}
        />
        <Group justify="space-between">
          {stored ? (
            <Button
              color="red"
              variant="outline"
              loading={busy === 'remove'}
              disabled={busy !== undefined}
              onClick={() => void discard()}
            >
              Remove threshold
            </Button>
          ) : (
            <span />
          )}
          <Group>
            <Button variant="default" disabled={busy !== undefined} onClick={onClose}>
              Cancel
            </Button>
            <Button type="submit" loading={busy === 'save'} disabled={busy !== undefined}>
              Save
            </Button>
          </Group>
        </Group>
      </Stack>
    </form>
  );
}

function ThresholdContent({ product, onBusy, onClose }: Omit<FormProps, 'stored' | 'reread'>) {
  const query = useThreshold(product.productId, product.threshold !== undefined);
  if (query.data === undefined) {
    return query.error ? (
      <ErrorState message={errorMessage(query.error)} onRetry={() => void query.refetch()} />
    ) : (
      <LoadingState />
    );
  }
  return (
    <ThresholdForm
      product={product}
      stored={query.data}
      reread={async () => {
        const result = await query.refetch();
        return result.isError ? undefined : { stored: result.data ?? null };
      }}
      onBusy={onBusy}
      onClose={onClose}
    />
  );
}

/** UC-INVENTORY-004: set, change or remove the low-stock threshold of one product. */
export function ThresholdDialog({
  product,
  opened,
  onClose,
}: {
  product: StockSummary;
  opened: boolean;
  onClose: () => void;
}) {
  const [busy, setBusy] = useState(false);
  return (
    <Modal
      opened={opened}
      onClose={() => {
        if (!busy) onClose();
      }}
      title={
        <Text fw={700} style={{ overflowWrap: 'anywhere' }}>
          Low-stock threshold of {product.sku}
        </Text>
      }
      closeButtonProps={{ 'aria-label': 'Close' }}
    >
      <ThresholdContent product={product} onBusy={setBusy} onClose={onClose} />
    </Modal>
  );
}
