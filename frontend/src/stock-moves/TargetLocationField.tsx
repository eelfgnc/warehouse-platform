import { Button, Group, Stack, Text, TextInput } from '@mantine/core';
import { useDebouncedValue } from '@mantine/hooks';
import { useRef, useState, type ReactNode, type Ref } from 'react';
import { errorMessage } from '../api/problemMessages';
import { useStorageLocations } from '../locations/api';
import { TYPE_LABELS } from '../locations/labels';
import { useFindLocation } from './api';
import type { Target } from './moveValues';

/** How many locations are offered to tap; the others are found by their code. */
const OFFERED = 8;

/** Why a location of the warehouse cannot be taken; the words belong to what it is wanted for. */
const MOVE_RULES = {
  deactivated: 'is deactivated, so nothing can be moved there.',
  storageOnly: 'Stock can only be moved to a storage location.',
};

interface Props {
  warehouseId: string;
  /** A location that cannot be taken because the stock is there. */
  sourceId?: string;
  label?: string;
  rules?: typeof MOVE_RULES;
  autoFocus?: boolean;
  value: Target | null;
  onChange: (value: Target | null) => void;
  error: ReactNode;
  inputRef: Ref<HTMLInputElement>;
}

/**
 * The target location, scanned or typed by its code, or tapped in the list. Only the whole code is
 * taken on Enter, so a fast scanner can never pick a location whose code merely starts the same.
 */
export function TargetLocationField({
  warehouseId,
  sourceId,
  value,
  onChange,
  error,
  inputRef,
  label = 'Target location',
  rules = MOVE_RULES,
  autoFocus = true,
}: Props) {
  const [text, setText] = useState('');
  const [refused, setRefused] = useState<string>();
  const [looking, setLooking] = useState(false);
  const latest = useRef(0);
  const find = useFindLocation(warehouseId);
  const term = text.trim().toUpperCase();
  const [debounced] = useDebouncedValue(term, 300);
  const locations = useStorageLocations(warehouseId, debounced);
  const offered = (locations.data?.content ?? [])
    .filter((l) => l.id !== sourceId && l.code.toUpperCase().startsWith(term))
    .slice(0, OFFERED);
  const searching = locations.isFetching || term !== debounced;

  const take = (target: Target) => {
    latest.current++;
    setLooking(false);
    setText('');
    setRefused(undefined);
    onChange(target);
  };

  const lookUp = async () => {
    if (!term) return;
    const request = ++latest.current;
    setLooking(true);
    setRefused(undefined);
    // the next scan must not be appended to this one
    setText('');
    try {
      const found = await find(term);
      if (request !== latest.current) return;
      if (!found) setRefused(`There is no location ${term} in this warehouse.`);
      else if (found.id === sourceId) {
        setRefused(`${found.code} is where the stock is now. Scan another location.`);
      } else if (!found.active) {
        setRefused(`${found.code} ${rules.deactivated}`);
      } else if (found.type !== 'STORAGE') {
        setRefused(
          `${found.code} is a ${TYPE_LABELS[found.type].toLowerCase()} location. ${rules.storageOnly}`,
        );
      } else take({ id: found.id, code: found.code });
    } catch (e) {
      if (request !== latest.current) return;
      setRefused(`${term} could not be checked. ${errorMessage(e)}`);
      setText(term);
    } finally {
      if (request === latest.current) setLooking(false);
    }
  };

  if (value) {
    return (
      <Stack gap={4}>
        <Group>
          <Text size="lg">
            To: <b>{value.code}</b>
          </Text>
          <Button variant="default" onClick={() => onChange(null)}>
            Change target
          </Button>
        </Group>
        {error && (
          <Text c="red" role="alert">
            {error}
          </Text>
        )}
      </Stack>
    );
  }

  return (
    <Stack gap="xs">
      <Group align="flex-end">
        <TextInput
          ref={inputRef}
          label={label}
          description="Scan or type its code and press Enter, or choose below"
          autoFocus={autoFocus}
          autoComplete="off"
          autoCapitalize="characters"
          spellCheck={false}
          w={{ base: '100%', xs: 360 }}
          value={text}
          error={refused ?? error}
          errorProps={{ role: 'alert' }}
          onChange={(e) => {
            setText(e.currentTarget.value);
            setRefused(undefined);
          }}
          onKeyDown={(e) => {
            if (e.key !== 'Enter') return;
            e.preventDefault();
            void lookUp();
          }}
        />
        <Button variant="default" loading={looking} onClick={() => void lookUp()}>
          Use this code
        </Button>
      </Group>
      {locations.error ? (
        <Group>
          <Text c="red">The locations could not be listed. {errorMessage(locations.error)}</Text>
          <Button variant="default" onClick={() => void locations.refetch()}>
            Load locations again
          </Button>
        </Group>
      ) : (
        <Group gap="xs" role="group" aria-label="Storage locations">
          {offered.map((l) => (
            <Button key={l.id} variant="light" onClick={() => take({ id: l.id, code: l.code })}>
              {l.code}
            </Button>
          ))}
          {offered.length === 0 && (
            <Text c="dimmed">
              {searching || locations.isPending
                ? 'Searching…'
                : 'No other active storage location starts like this'}
            </Text>
          )}
        </Group>
      )}
    </Stack>
  );
}
