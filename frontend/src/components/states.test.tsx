import { screen } from '@testing-library/react';
import { renderWithProviders } from '../test/render';
import { EmptyState } from './EmptyState';
import { ErrorState } from './ErrorState';
import { LoadingState } from './LoadingState';

describe('state components', () => {
  it('renders loading', () => {
    renderWithProviders(<LoadingState label="Fetching" />);
    expect(screen.getByRole('status')).toHaveTextContent('Fetching');
  });

  it('renders empty with description and action', () => {
    renderWithProviders(
      <EmptyState title="No items" description="Add one" action={<button>Add</button>} />,
    );
    expect(screen.getByText('No items')).toBeInTheDocument();
    expect(screen.getByText('Add one')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Add' })).toBeInTheDocument();
  });

  it('renders error with retry', () => {
    const onRetry = vi.fn();
    renderWithProviders(<ErrorState message="Failed" onRetry={onRetry} />);
    expect(screen.getByRole('alert')).toHaveTextContent('Failed');
    screen.getByRole('button', { name: 'Try again' }).click();
    expect(onRetry).toHaveBeenCalled();
  });
});
