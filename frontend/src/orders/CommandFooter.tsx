import { Alert, Button, Group, Stack } from '@mantine/core';
import { Link } from 'react-router-dom';
import type { OrderCommand } from './useOrderCommand';

interface Props {
  command: OrderCommand;
  /** As in "the packing was not recorded". */
  what: string;
  submitLabel: string;
  back: { path: string; label: string };
}

/** What became of the last attempt, next to the buttons where the worker is looking. */
export function CommandFooter({ command, what, submitLabel, back }: Props) {
  const { saving, unconfirmed, failure } = command;
  return (
    <>
      {failure && (
        <Alert
          color="red"
          role="alert"
          title={
            unconfirmed
              ? `We could not confirm that the ${what} was recorded`
              : `The ${what} was not recorded`
          }
        >
          <Stack gap="xs">
            {failure.map((message) => (
              <span key={message}>{message}</span>
            ))}
            {unconfirmed && <span>Sending it again does not record it twice.</span>}
          </Stack>
        </Alert>
      )}
      <Group>
        {unconfirmed ? (
          <>
            {/* the keys keep React from turning a tapped button into the submit button */}
            <Button key="again" loading={saving} onClick={command.resend}>
              Send again
            </Button>
            <Button key="change" variant="default" disabled={saving} onClick={command.forget}>
              Change my entries
            </Button>
          </>
        ) : (
          <Button key="submit" type="submit" loading={saving}>
            {submitLabel}
          </Button>
        )}
        <Button component={Link} to={back.path} variant="default">
          {back.label}
        </Button>
      </Group>
    </>
  );
}
