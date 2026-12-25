import { useQuery } from '@tanstack/react-query';
import { useMemo } from 'react';
import { useAuth } from 'react-oidc-context';
import { createApiClient } from '../api/client';
import type { paths } from '../api/generated/warehouse-service';
import { unwrap } from '../api/problem';
import { useCurrentUser } from '../auth/useCurrentUser';

const KEY = 'order-actor-names';
const STALE_TIME = 5 * 60_000;
/** The most user IDs the staff list takes in one request; also a page that holds them all. */
const MAX_IDS = 50;
/** One value that is not a UUID would fail the whole request. */
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

export const shortUserId = (userId: string): string => `User ${userId.slice(0, 8)}`;

/**
 * Names for user IDs (the token `sub`), for managers and admins, looked up in the staff list.
 * Everyone else, and every ID that is not found, gets the short ID.
 */
export function useStaffNames(userIds: string[]): (userId: string) => string {
  const token = useAuth().user?.access_token;
  const api = useMemo(() => createApiClient<paths>(() => token, window.location.origin), [token]);
  const roles = useCurrentUser()?.roles ?? [];
  const allowed = roles.includes('WAREHOUSE_MANAGER') || roles.includes('ADMIN');
  const wanted = [...new Set(userIds)].filter((id) => UUID.test(id)).sort();

  const names = useQuery({
    queryKey: [KEY, wanted],
    enabled: allowed && wanted.length > 0,
    staleTime: STALE_TIME,
    retry: false,
    queryFn: async () => {
      const batches: string[][] = [];
      for (let i = 0; i < wanted.length; i += MAX_IDS) batches.push(wanted.slice(i, i + MAX_IDS));
      const lists = await Promise.all(
        batches.map(async (userId) =>
          unwrap(
            await api.GET('/api/v1/staff-members', {
              params: { query: { userId, size: MAX_IDS } },
            }),
          ),
        ),
      );
      return Object.fromEntries(
        lists
          .flatMap((list) => list.content)
          .map((member) => [member.keycloakUserId, `${member.firstName} ${member.lastName}`]),
      );
    },
  });

  return (userId) => names.data?.[userId] ?? shortUserId(userId);
}
