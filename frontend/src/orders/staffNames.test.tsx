import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { renderHook, waitFor } from '@testing-library/react';
import type { ReactNode } from 'react';
import { useAuth } from 'react-oidc-context';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { fakeAuth } from '../test/auth';
import { useStaffNames } from './staffNames';

vi.mock('react-oidc-context', () => ({ useAuth: vi.fn() }));

const userId = (i: number) => `aaaaaaaa-0000-4000-8000-${String(i).padStart(12, '0')}`;
let requests: URL[] = [];
let status = 200;

beforeEach(() => {
  requests = [];
  status = 200;
  vi.stubGlobal('fetch', async (input: Request) => {
    const url = new URL(input.url);
    requests.push(url);
    // every ID but the first is a staff member
    const content = url.searchParams
      .getAll('userId')
      .filter((id) => id !== userId(0))
      .map((id) => ({ keycloakUserId: id, firstName: 'Pat', lastName: id.slice(-3) }));
    return new Response(JSON.stringify({ content }), {
      status,
      headers: { 'Content-Type': 'application/json' },
    });
  });
});

afterEach(() => vi.unstubAllGlobals());

function names(userIds: string[], roles = ['WAREHOUSE_MANAGER']) {
  vi.mocked(useAuth).mockReturnValue(fakeAuth({ roles }));
  const client = new QueryClient();
  const wrapper = ({ children }: { children: ReactNode }) => (
    <QueryClientProvider client={client}>{children}</QueryClientProvider>
  );
  return renderHook(() => useStaffNames(userIds), { wrapper }).result;
}

describe('useStaffNames', () => {
  it('asks once for all IDs and keeps the short ID of those not found', async () => {
    const result = names([userId(1), userId(0), userId(1), 'system']);
    await waitFor(() => expect(result.current(userId(1))).toBe('Pat 001'));
    expect(result.current(userId(0))).toBe('User aaaaaaaa');
    expect(result.current('system')).toBe('User system');
    expect(requests).toHaveLength(1);
    const asked = requests[0] as URL;
    expect(asked.pathname).toBe('/api/v1/staff-members');
    expect(asked.searchParams.getAll('userId')).toEqual([userId(0), userId(1)]);
    expect(asked.searchParams.get('size')).toBe('50');
  });

  it('splits more IDs than one request takes', async () => {
    const result = names(Array.from({ length: 120 }, (_, i) => userId(i + 1)));
    await waitFor(() => expect(result.current(userId(120))).toBe('Pat 120'));
    expect(result.current(userId(1))).toBe('Pat 001');
    expect(requests.map((r) => r.searchParams.getAll('userId').length)).toEqual([50, 50, 20]);
  });

  it('keeps the short IDs when the request fails', async () => {
    status = 503;
    const result = names([userId(1)]);
    await waitFor(() => expect(requests).toHaveLength(1));
    expect(result.current(userId(1))).toBe('User aaaaaaaa');
  });

  it('does not ask for a worker', () => {
    const result = names([userId(1)], ['WAREHOUSE_WORKER']);
    expect(result.current(userId(1))).toBe('User aaaaaaaa');
    expect(requests).toHaveLength(0);
  });
});
