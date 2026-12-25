import type { SelectProps } from '@mantine/core';
import { screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderWithProviders } from '../test/render';
import { WarehouseForm } from './WarehouseForm';

const selectRendered = vi.hoisted(() => vi.fn());

// Counts how often a select renders; it is otherwise the real one.
vi.mock('@mantine/core', async (importOriginal) => {
  const core = await importOriginal<typeof import('@mantine/core')>();
  const Select = (props: SelectProps) => {
    selectRendered();
    return <core.Select {...props} />;
  };
  // The theme calls Select.extend, so the statics come along.
  return { ...core, Select: Object.assign(Select, { extend: core.Select.extend }) };
});

// jsdom has no scrolling; the list scrolls its highlighted option into view.
Element.prototype.scrollIntoView ??= () => {};

const form = () => (
  <WarehouseForm submitLabel="Create" cancelTo="/" onSubmit={() => Promise.resolve()} />
);
const timeZone = () => screen.getByRole('combobox', { name: /^Time zone/ });
// By text: an option of a list that has just been shown may not have an accessible name in jsdom yet.
const option = (name: string) =>
  screen.getByText(name, { selector: '[role="option"] span' }).closest('[role="option"]');

describe('WarehouseForm selects', () => {
  it('are not rendered while another field is typed in', async () => {
    const user = userEvent.setup();
    renderWithProviders(form());
    const before = selectRendered.mock.calls.length;
    expect(before).toBeGreaterThan(0);

    await user.type(screen.getByRole('textbox', { name: /^Name/ }), 'Main hall');
    await user.type(screen.getByRole('textbox', { name: /^City/ }), 'Ankara');

    expect(selectRendered).toHaveBeenCalledTimes(before);
  });

  it('chooses a time zone with the keyboard and reopens at it', async () => {
    const user = userEvent.setup();
    renderWithProviders(form());

    await user.type(timeZone(), 'europe/istan');
    await user.keyboard('{ArrowDown}{Enter}');
    expect(timeZone()).toHaveValue('Europe/Istanbul');

    await user.keyboard('{ArrowDown}');
    expect(option('Europe/Istanbul')).toHaveAttribute('data-combobox-selected');
    await user.keyboard('{ArrowDown}{Enter}');
    expect(timeZone()).toHaveValue('Europe/Jersey');
  });
});
