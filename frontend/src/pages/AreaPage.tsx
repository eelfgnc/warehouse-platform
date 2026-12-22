import { Button, Group, Stack, Title } from '@mantine/core';
import { Link } from 'react-router-dom';
import { AREAS, type AreaId } from '../auth/roles';
import { EmptyState } from '../components/EmptyState';

interface AreaPageProps {
  title: string;
  /** Shows the screens of this area; without screens the page is a placeholder. */
  areaId?: AreaId;
}

/** Start page of a role area. */
export function AreaPage({ title, areaId }: AreaPageProps) {
  const screens = AREAS.find((a) => a.id === areaId)?.screens ?? [];
  return (
    <Stack>
      <Title order={2}>{title}</Title>
      {screens.length > 0 ? (
        <Group>
          {screens.map((s) => (
            <Button key={s.path} component={Link} to={s.path} variant="default">
              {s.label}
            </Button>
          ))}
        </Group>
      ) : (
        <EmptyState title="Nothing here yet" description="Screens for this area are coming soon." />
      )}
    </Stack>
  );
}
