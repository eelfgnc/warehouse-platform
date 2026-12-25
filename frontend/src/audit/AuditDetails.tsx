import { List, Stack, Text } from '@mantine/core';
import { humanize } from './labels';
import classes from './audit.module.css';

/** Deeper than this a value is shown as it was sent. */
const MAX_DEPTH = 6;

/**
 * `details` differs from action to action and new actions bring new shapes, so it is walked
 * generically. Everything is rendered as text, never as markup.
 */
export function AuditDetails({ details }: { details: object }) {
  if (Object.keys(details).length === 0) return <Text c="dimmed">No details</Text>;
  return <Value value={details} depth={0} />;
}

function Value({ value, depth }: { value: unknown; depth: number }) {
  if (value === null || value === undefined || value === '') return <Text c="dimmed">None</Text>;
  if (typeof value === 'boolean') return <Text>{value ? 'Yes' : 'No'}</Text>;
  if (typeof value !== 'object') return <Text className={classes.value}>{String(value)}</Text>;
  if (depth >= MAX_DEPTH) return <Text className={classes.value}>{JSON.stringify(value)}</Text>;
  if (Array.isArray(value)) {
    if (value.length === 0) return <Text c="dimmed">None</Text>;
    return (
      <List>
        {value.map((item, index) => (
          <List.Item key={index}>
            <Value value={item} depth={depth + 1} />
          </List.Item>
        ))}
      </List>
    );
  }
  const fields = Object.entries(value);
  if (fields.length === 0) return <Text c="dimmed">None</Text>;
  return (
    <Stack component="dl" gap="xs" m={0}>
      {fields.map(([key, field]) => (
        <div key={key} className={depth > 0 ? classes.nested : undefined}>
          <Text component="dt" size="sm" fw={600} className={classes.value}>
            {humanize(key)}
          </Text>
          <dd className={classes.field}>
            <Value value={field} depth={depth + 1} />
          </dd>
        </div>
      ))}
    </Stack>
  );
}
