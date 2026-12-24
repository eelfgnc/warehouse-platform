import { Button, Group, Modal, Stack, Text } from '@mantine/core';
import { useCallback } from 'react';
import { useBeforeUnload, useBlocker } from 'react-router-dom';

interface LeaveGuardProps {
  /** Read at the moment of leaving: whether a one-time password would be lost. */
  atRisk: () => boolean;
  /** What leaving means right now. */
  warning: string;
}

/** Asks before the page with a coming or shown one-time password is left, reloaded or closed. */
export function LeaveGuard({ atRisk, warning }: LeaveGuardProps) {
  const blocker = useBlocker(
    ({ currentLocation, nextLocation }) =>
      currentLocation.pathname !== nextLocation.pathname && atRisk(),
  );
  useBeforeUnload(
    useCallback(
      (event: BeforeUnloadEvent) => {
        if (atRisk()) event.preventDefault();
      },
      [atRisk],
    ),
  );

  // mounted only while blocked, so that it lies above the password dialog
  if (blocker.state !== 'blocked') return null;
  return (
    <Modal opened onClose={() => blocker.reset()} title="Leave this page?" zIndex={300}>
      <Stack>
        <Text>{warning}</Text>
        <Group justify="flex-end">
          <Button variant="default" onClick={() => blocker.reset()}>
            Stay on this page
          </Button>
          <Button color="red" onClick={() => blocker.proceed()}>
            Leave
          </Button>
        </Group>
      </Stack>
    </Modal>
  );
}
