import { Anchor, Text } from '@mantine/core';
import type { ReactNode } from 'react';
import { Link } from 'react-router-dom';
import { useCurrentUser } from '../auth/useCurrentUser';
import classes from './audit.module.css';
import { resourcePath } from './links';

interface ResourceLinkProps {
  type: string;
  id: string;
  /** What to show for the ID. */
  label: ReactNode;
}

export function ResourceLink({ type, id, label }: ResourceLinkProps) {
  const path = resourcePath(type, id, useCurrentUser()?.roles ?? []);
  if (!path) return <Text className={classes.value}>{label}</Text>;
  return (
    <Anchor
      component={Link}
      to={path}
      className={classes.target}
      // the row opens the entry, the link the resource
      onClick={(e: React.MouseEvent) => e.stopPropagation()}
    >
      {label}
    </Anchor>
  );
}
