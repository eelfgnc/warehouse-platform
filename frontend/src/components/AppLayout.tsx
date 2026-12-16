import { AppShell, Burger, Button, Group, NavLink, Text, Title } from '@mantine/core';
import { useDisclosure } from '@mantine/hooks';
import { NavLink as RouterLink, Outlet, useLocation } from 'react-router-dom';
import { useAuth } from 'react-oidc-context';
import { areasFor } from '../auth/roles';
import { useCurrentUser } from '../auth/useCurrentUser';
import classes from './AppLayout.module.css';

/** App shell: header with user and logout, navigation limited to the areas of the user's roles. */
export function AppLayout() {
  const [opened, { toggle }] = useDisclosure();
  const auth = useAuth();
  const user = useCurrentUser();
  // Warehouse screens are tablet-first: larger controls, at least 44 px (ADR-0016).
  const touch = useLocation().pathname.startsWith('/warehouse');
  const areas = user ? areasFor(user.roles) : [];

  return (
    <AppShell
      header={{ height: 60 }}
      navbar={{ width: 240, breakpoint: 'sm', collapsed: { mobile: !opened } }}
      padding="md"
    >
      <AppShell.Header>
        <Group h="100%" px="md" justify="space-between">
          <Group>
            <Burger
              opened={opened}
              onClick={toggle}
              hiddenFrom="sm"
              size={touch ? 44 : 'sm'}
              aria-label="Menu"
            />
            <Title order={4}>Warehouse Fulfillment Platform</Title>
          </Group>
          <Group>
            {user && <Text size="sm">{user.name}</Text>}
            <Button
              variant="default"
              size={touch ? 'lg' : 'sm'}
              onClick={() => void auth.signoutRedirect()}
            >
              Log out
            </Button>
          </Group>
        </Group>
      </AppShell.Header>
      <AppShell.Navbar p="md" aria-label="Main navigation">
        {areas.map((a) => (
          <NavLink
            key={a.id}
            component={RouterLink}
            to={a.path}
            end
            label={a.label}
            className={touch ? classes.touchLink : undefined}
          />
        ))}
      </AppShell.Navbar>
      <AppShell.Main>
        <Outlet />
      </AppShell.Main>
    </AppShell>
  );
}
