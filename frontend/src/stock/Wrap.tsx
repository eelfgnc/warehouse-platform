import { Box, type BoxProps } from '@mantine/core';
import type { ReactNode } from 'react';

/**
 * Lets a long SKU, name or serial break anywhere, so that it cannot push the other columns or the
 * page off the screen. In a table `miw` keeps the column from shrinking to single letters.
 */
export function Wrap({
  children,
  ...size
}: Pick<BoxProps, 'miw' | 'maw'> & { children: ReactNode }) {
  return (
    <Box {...size} style={{ overflowWrap: 'anywhere' }}>
      {children}
    </Box>
  );
}
