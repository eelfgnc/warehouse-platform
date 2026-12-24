import { Alert, Button, Code, Group, Modal, Stack, Text } from '@mantine/core';
import { useClipboard } from '@mantine/hooks';

interface OneTimePasswordDialogProps {
  username: string;
  password: string;
  /** The admin confirms that the password is noted; the caller must then drop it. */
  onConfirm: () => void;
}

/**
 * Shows the one-time password (UC-WAREHOUSE-010 step 8). It closes only with the confirming button:
 * the password cannot be shown a second time.
 */
export function OneTimePasswordDialog({
  username,
  password,
  onConfirm,
}: OneTimePasswordDialogProps) {
  const clipboard = useClipboard();
  return (
    <Modal
      opened
      // no accidental way out: no close button, no Escape, no click outside
      onClose={() => {}}
      withCloseButton={false}
      closeOnEscape={false}
      closeOnClickOutside={false}
      title="One-time password"
    >
      <Stack>
        <Alert color="yellow" role="alert">
          This password is shown only once. Copy it or write it down and hand it to the person now.
          They have to change it at their first sign-in.
        </Alert>
        <Text size="sm">
          Username: <strong>{username}</strong>
        </Text>
        <Code block fz="lg" aria-label="Temporary password">
          {password}
        </Code>
        {clipboard.error && (
          <Text c="red" size="sm" role="alert">
            Copying did not work. Select the password and copy it by hand.
          </Text>
        )}
        <Group justify="space-between">
          <Button variant="default" data-autofocus onClick={() => clipboard.copy(password)}>
            {clipboard.copied ? 'Copied' : 'Copy password'}
          </Button>
          <Button onClick={onConfirm}>I have noted the password</Button>
        </Group>
      </Stack>
    </Modal>
  );
}
