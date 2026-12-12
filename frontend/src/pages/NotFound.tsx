import { Button } from '@mantine/core';
import { Link } from 'react-router-dom';
import { EmptyState } from '../components/EmptyState';

export function NotFound() {
  return (
    <EmptyState
      title="Page not found"
      action={
        <Button component={Link} to="/">
          Go to start page
        </Button>
      }
    />
  );
}
