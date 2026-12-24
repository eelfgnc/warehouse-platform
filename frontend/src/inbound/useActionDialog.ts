import { useDisclosure } from '@mantine/hooks';
import { useState } from 'react';

/** What the dialog was opened for; a command always carries the version the user has seen. */
export function useActionDialog<T extends { version: number }>(current: T) {
  const [seen, setSeen] = useState(current);
  const [opened, { open, close }] = useDisclosure();
  return {
    opened,
    close,
    seen,
    stale: current.version !== seen.version,
    open: () => {
      setSeen(current);
      open();
    },
  };
}
