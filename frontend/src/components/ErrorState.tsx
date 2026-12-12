import { Alert, Button, Center, Stack } from '@mantine/core';

interface ErrorStateProps {
  title?: string;
  message: string;
  onRetry?: () => void;
  retryLabel?: string;
}

export function ErrorState({
  title = 'Something went wrong',
  message,
  onRetry,
  retryLabel = 'Try again',
}: ErrorStateProps) {
  return (
    <Center mih={200}>
      <Stack align="center" maw={480}>
        <Alert color="red" title={title} role="alert">
          {message}
        </Alert>
        {onRetry && <Button onClick={onRetry}>{retryLabel}</Button>}
      </Stack>
    </Center>
  );
}
