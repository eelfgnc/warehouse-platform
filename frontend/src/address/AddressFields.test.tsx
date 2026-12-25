import { Button, type SelectProps } from '@mantine/core';
import { useForm } from '@mantine/form';
import { screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderWithProviders } from '../test/render';
import { addressValidation, toAddressValues } from './address';
import { AddressFields } from './AddressFields';

const selectRendered = vi.hoisted(() => vi.fn());

// Counts how often the country select renders; it is otherwise the real one.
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

function Form({ onSubmit }: { onSubmit: (country: string | null) => void }) {
  const form = useForm({
    initialValues: { address: toAddressValues() },
    validate: { address: addressValidation },
  });
  return (
    <form onSubmit={form.onSubmit((values) => onSubmit(values.address.country))} noValidate>
      <AddressFields inputProps={form.getInputProps} />
      <Button type="submit">Save</Button>
    </form>
  );
}

const country = () => screen.getByRole('combobox', { name: /^Country/ });
// By text: an option of a list that has just been shown may not have an accessible name in jsdom yet.
const option = (name: string) =>
  screen
    .getByText(name, { selector: '[role="option"] span' })
    .closest('[role="option"]') as HTMLElement;

describe('AddressFields', () => {
  it('does not render the country select while another field is typed in', async () => {
    const user = userEvent.setup();
    renderWithProviders(<Form onSubmit={vi.fn()} />);
    const before = selectRendered.mock.calls.length;
    expect(before).toBeGreaterThan(0);

    await user.type(screen.getByRole('textbox', { name: /^City/ }), 'Ankara');
    await user.type(screen.getByRole('textbox', { name: /^Region/ }), 'Central');

    expect(selectRendered).toHaveBeenCalledTimes(before);
  });

  it('searches and chooses a country with the keyboard', async () => {
    const user = userEvent.setup();
    const onSubmit = vi.fn();
    renderWithProviders(<Form onSubmit={onSubmit} />);
    await user.type(screen.getByRole('textbox', { name: /^Street and number/ }), '1 Dock Road');
    await user.type(screen.getByRole('textbox', { name: /^City/ }), 'Berlin');

    await user.type(country(), 'germ');
    await user.keyboard('{ArrowDown}{Enter}');
    expect(country()).toHaveValue('Germany');

    // Reopened by keyboard, the highlight starts at the chosen country.
    await user.keyboard('{ArrowDown}');
    expect(option('Germany')).toHaveAttribute('data-combobox-selected');
    await user.keyboard('{ArrowDown}{Enter}');
    expect(country()).toHaveValue('Ghana');

    await user.click(screen.getByRole('button', { name: 'Save' }));
    expect(onSubmit).toHaveBeenCalledWith('GH');
  });

  it('asks for a country and takes the error away once one is chosen', async () => {
    const user = userEvent.setup();
    const onSubmit = vi.fn();
    renderWithProviders(<Form onSubmit={onSubmit} />);
    await user.click(screen.getByRole('button', { name: 'Save' }));
    expect(screen.getByText('Select a country')).toBeInTheDocument();
    expect(onSubmit).not.toHaveBeenCalled();

    await user.click(country());
    await user.click(option('Germany'));
    expect(screen.queryByText('Select a country')).not.toBeInTheDocument();
  });
});
