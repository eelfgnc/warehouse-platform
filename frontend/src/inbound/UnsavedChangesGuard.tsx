import { Button, Group, Modal, Stack, Text } from '@mantine/core';
import { useCallback } from 'react';
import { useBeforeUnload, useBlocker } from 'react-router-dom';

/**
 * Asks before typed input is lost: on navigation inside the app and, with the browser's own dialog,
 * on reload or closing the tab. `hasChanges` is read at that moment.
 */
export function UnsavedChangesGuard({
  hasChanges,
  saving,
}: {
  hasChanges: () => boolean;
  saving: boolean;
}) {
  const blocker = useBlocker(
    ({ currentLocation, nextLocation }) =>
      currentLocation.pathname !== nextLocation.pathname && hasChanges(),
  );
  useBeforeUnload(
    useCallback(
      (event: BeforeUnloadEvent) => {
        if (hasChanges()) event.preventDefault();
      },
      [hasChanges],
    ),
  );

  const blocked = blocker.state === 'blocked';
  return (
    <Modal opened={blocked} onClose={() => blocker.reset?.()} title="Discard your changes?">
      <Stack>
        <Text>
          {saving
            ? 'Your changes are still being saved. They may be saved even if you leave now.'
            : 'Your changes on this shipment are not saved.'}
        </Text>
        <Group justify="flex-end">
          <Button variant="default" onClick={() => blocker.reset?.()}>
            Keep editing
          </Button>
          <Button color="red" onClick={() => blocker.proceed?.()}>
            Discard changes
          </Button>
        </Group>
      </Stack>
    </Modal>
  );
}
