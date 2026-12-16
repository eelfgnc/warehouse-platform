import { Button } from '@mantine/core';
import { Link } from 'react-router-dom';
import { EmptyState } from '../components/EmptyState';

/** Shown inside the app shell when the user's role does not allow the requested area. */
export function Forbidden({ landingPath }: { landingPath: string }) {
  return (
    <EmptyState
      title="Access denied"
      description="Your role does not allow you to open this area."
      action={
        <Button component={Link} to={landingPath}>
          Go to your area
        </Button>
      }
    />
  );
}
