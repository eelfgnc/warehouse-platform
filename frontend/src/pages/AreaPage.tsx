import { Stack, Title } from '@mantine/core';
import { EmptyState } from '../components/EmptyState';

/** Empty placeholder for a role area; feature screens come from the use cases. */
export function AreaPage({ title }: { title: string }) {
  return (
    <Stack>
      <Title order={2}>{title}</Title>
      <EmptyState title="Nothing here yet" description="Screens for this area are coming soon." />
    </Stack>
  );
}
