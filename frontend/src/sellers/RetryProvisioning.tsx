import { Alert, Button, Group, Modal, Stack, Text } from '@mantine/core';
import { notifications } from '@mantine/notifications';
import { useRef, useState } from 'react';
import { errorMessage } from '../api/problemMessages';
import { isUnconfirmed } from '../inbound/outcome';
import { useRetryProvisioning } from './api';
import type { ProvisioningStatus, Seller } from './types';

/** What a retry does, per status (UC-SELLER-006: allowed in every one). */
const EFFECTS: Record<ProvisioningStatus, string> = {
  PENDING: 'The next attempt starts now instead of after the waiting time.',
  FAILED: 'A new series of automatic attempts starts.',
  SYNCED:
    'The access of the seller is written to the sign-in service again, for example after it was changed there by hand.',
};

export function RetryProvisioning({ seller }: { seller: Seller }) {
  const [opened, setOpened] = useState(false);
  const retry = useRetryProvisioning(seller.id);
  // the loading state of the button alone does not stop a fast second click
  const inFlight = useRef(false);
  // A request without a known result is repeated under its key, so it is not carried out twice. Once
  // the seller or its sync has moved on, a repetition would only return the old answer: new key.
  const attempt = useRef({ state: '', key: '' });

  const open = () => {
    retry.reset();
    setOpened(true);
  };
  const close = () => setOpened(false);

  const confirm = () => {
    if (inFlight.current) return;
    inFlight.current = true;
    const state = JSON.stringify([seller.id, seller.version, seller.lastAttemptAt]);
    if (attempt.current.state !== state) attempt.current = { state, key: crypto.randomUUID() };
    retry.mutate(attempt.current.key, {
      onSuccess: () => {
        attempt.current = { state: '', key: '' };
        close();
        notifications.show({ message: 'The account sync was queued. It runs in the background.' });
      },
      onSettled: () => {
        inFlight.current = false;
      },
    });
  };

  const unconfirmed = retry.error !== null && isUnconfirmed(retry.error);

  return (
    <>
      <Button variant="default" onClick={open}>
        Retry provisioning
      </Button>
      <Modal
        opened={opened}
        // while the request runs the dialog stays open, so its result is always shown
        onClose={() => {
          if (!retry.isPending) close();
        }}
        title="Retry provisioning"
      >
        <Stack>
          {retry.error && (
            <Alert
              color="red"
              role="alert"
              title={unconfirmed ? 'We could not confirm that the sync was queued' : undefined}
            >
              {errorMessage(retry.error)}
              {unconfirmed && ' You can safely try again.'}
            </Alert>
          )}
          <Text>{EFFECTS[seller.provisioningStatus]}</Text>
          <Group justify="flex-end">
            <Button variant="default" disabled={retry.isPending} onClick={close}>
              Cancel
            </Button>
            <Button loading={retry.isPending} onClick={confirm}>
              Confirm
            </Button>
          </Group>
        </Stack>
      </Modal>
    </>
  );
}
