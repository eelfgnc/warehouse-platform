import { Text } from '@mantine/core';
import { changeText } from './labels';

export function Change({ delta }: { delta: number }) {
  return (
    <Text span inherit fw={700} c={delta > 0 ? 'teal.9' : 'red.8'} style={{ whiteSpace: 'nowrap' }}>
      {changeText(delta)}
    </Text>
  );
}
