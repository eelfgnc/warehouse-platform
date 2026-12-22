import { Button, Center, Group, Stack, Text, Title } from '@mantine/core';
import { useAuth } from 'react-oidc-context';

/** The start page of visitors who are not signed in. Links to other pages go straight to the sign-in. */
export function Welcome() {
  const auth = useAuth();
  const state = { returnTo: '/' };
  return (
    <Center mih="100vh">
      <Stack align="center" ta="center" maw={480} p="md">
        <Title order={1}>Warehouse Fulfillment Platform</Title>
        <Text c="dimmed">
          Store your products in our warehouse and let us ship your orders. New here? Register and
          apply as a seller.
        </Text>
        <Group justify="center">
          <Button onClick={() => void auth.signinRedirect({ state })}>Sign in</Button>
          {/* prompt=create opens the registration form of Keycloak instead of the login form */}
          <Button
            variant="default"
            onClick={() => void auth.signinRedirect({ state, prompt: 'create' })}
          >
            Register
          </Button>
        </Group>
      </Stack>
    </Center>
  );
}
