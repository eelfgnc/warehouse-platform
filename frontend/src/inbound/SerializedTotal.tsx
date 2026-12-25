import { Text } from '@mantine/core';
import { MAX_SHIPMENT_SERIALIZED_UNITS } from './serializedUnits';

interface Props {
  total: number;
  /** What to do about a total over the limit. */
  overMessage: (total: number) => string;
}

/** Changes while typing, so it is deliberately no live region; a refused submit is an alert. */
export function SerializedTotal({ total, overMessage }: Props) {
  const over = total > MAX_SHIPMENT_SERIALIZED_UNITS;
  return (
    <Text size="sm" c={over ? 'red' : 'dimmed'}>
      {over
        ? overMessage(total)
        : `Serialized units in this shipment: ${total.toLocaleString('en-US')} of at most ${MAX_SHIPMENT_SERIALIZED_UNITS.toLocaleString('en-US')}.`}
    </Text>
  );
}
