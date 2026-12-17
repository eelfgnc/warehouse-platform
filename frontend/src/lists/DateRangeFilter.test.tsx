import { fireEvent, render, screen } from '@testing-library/react';
import { MantineProvider } from '@mantine/core';
import { useState } from 'react';
import { renderWithProviders } from '../test/render';
import { DateRangeFilter } from './DateRangeFilter';
import type { DateRange } from './dateRange';
import { theme } from '../theme';

describe('DateRangeFilter', () => {
  it('keeps partial years typed one digit at a time and reports once, on blur', () => {
    const onChange = vi.fn();
    renderWithProviders(<DateRangeFilter value={{}} onChange={onChange} />);
    const from = screen.getByLabelText('From');
    for (const partial of ['0002-03-10', '0020-03-10', '0202-03-10', '2026-03-10']) {
      fireEvent.change(from, { target: { value: partial } });
      expect(from).toHaveValue(partial);
    }
    expect(onChange).not.toHaveBeenCalled();
    fireEvent.blur(from);
    expect(onChange).toHaveBeenCalledTimes(1);
    expect(onChange).toHaveBeenLastCalledWith({ from: '2026-03-10', to: undefined });
  });

  it('commits on Enter and reports a cleared field', () => {
    const onChange = vi.fn();
    renderWithProviders(<DateRangeFilter value={{ to: '2026-05-01' }} onChange={onChange} />);
    fireEvent.change(screen.getByLabelText('From'), { target: { value: '2026-04-01' } });
    fireEvent.keyDown(screen.getByLabelText('From'), { key: 'Enter' });
    expect(onChange).toHaveBeenLastCalledWith({ from: '2026-04-01', to: '2026-05-01' });
    fireEvent.change(screen.getByLabelText('To'), { target: { value: '' } });
    fireEvent.blur(screen.getByLabelText('To'));
    expect(onChange).toHaveBeenLastCalledWith({ from: '2026-04-01', to: undefined });
  });

  it('does not report an unchanged value', () => {
    const onChange = vi.fn();
    renderWithProviders(<DateRangeFilter value={{ from: '2026-04-01' }} onChange={onChange} />);
    fireEvent.blur(screen.getByLabelText('From'));
    expect(onChange).not.toHaveBeenCalled();
  });

  it('flags a range whose end is before its start and does not report it', () => {
    const onChange = vi.fn();
    renderWithProviders(
      <DateRangeFilter value={{ from: '2026-05-02', to: '2026-05-03' }} onChange={onChange} />,
    );
    fireEvent.change(screen.getByLabelText('To'), { target: { value: '2026-05-01' } });
    expect(screen.getByText(/must not be before/)).toBeInTheDocument();
    fireEvent.blur(screen.getByLabelText('To'));
    expect(onChange).not.toHaveBeenCalled();
  });

  it('shows outside changes of the value (back navigation, reset filters)', () => {
    function Host() {
      const [range, setRange] = useState<DateRange>({ from: '2026-04-01' });
      return (
        <>
          <DateRangeFilter value={range} onChange={setRange} />
          <button type="button" onClick={() => setRange({})}>
            reset
          </button>
        </>
      );
    }
    render(
      <MantineProvider theme={theme}>
        <Host />
      </MantineProvider>,
    );
    fireEvent.change(screen.getByLabelText('From'), { target: { value: '0002-04-01' } });
    fireEvent.click(screen.getByText('reset'));
    expect(screen.getByLabelText('From')).toHaveValue('');
  });
});
