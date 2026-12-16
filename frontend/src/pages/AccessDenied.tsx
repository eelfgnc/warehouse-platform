import { Button, Center, Stack, Text, Title } from '@mantine/core';
import { useAuth } from 'react-oidc-context';

/** Shown to signed-in users who hold none of the application's roles. */
export function AccessDenied() {
  const auth = useAuth();
  return (
    <Center mih="100vh">
      <Stack align="center" ta="center" maw={480} p="md">
        <Title order={2}>Access denied</Title>
        <Text c="dimmed">
          Your account has no role for this application yet. Contact an administrator if you think
          this is a mistake.
        </Text>
        <Button variant="default" onClick={() => void auth.signoutRedirect()}>
          Log out
        </Button>
      </Stack>
    </Center>
  );
}
