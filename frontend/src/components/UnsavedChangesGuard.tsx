import { Button, Group, Modal, Stack, Text } from '@mantine/core';
import { useCallback, useEffect } from 'react';
import { useBeforeUnload, useBlocker } from 'react-router-dom';

/**
 * Asks before typed input is lost: on navigation inside the app and, with the browser's own dialog,
 * on reload or closing the tab. `hasChanges` is read at that moment.
 */
export function UnsavedChangesGuard({
  hasChanges,
  saving,
  subject = 'this shipment',
  leaveWhenSaved = false,
}: {
  hasChanges: () => boolean;
  saving: boolean;
  /** What the changes are on, as in "Your changes on ... are not saved". */
  subject?: string;
  /** For forms that stay open after a save: then a save that ends while asking lets the user go. */
  leaveWhenSaved?: boolean;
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
  useEffect(() => {
    if (leaveWhenSaved && blocker.state === 'blocked' && !saving && !hasChanges()) {
      blocker.proceed();
    }
  }, [leaveWhenSaved, blocker, saving, hasChanges]);
  return (
    <Modal opened={blocked} onClose={() => blocker.reset?.()} title="Discard your changes?">
      <Stack>
        <Text>
          {saving
            ? 'Your changes are still being saved. They may be saved even if you leave now.'
            : `Your changes on ${subject} are not saved.`}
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
