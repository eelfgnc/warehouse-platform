import { useQuery, useQueryClient } from '@tanstack/react-query';
import { useMemo } from 'react';
import { useAuth } from 'react-oidc-context';
import { createApiClient } from '../api/client';
import type { paths } from '../api/generated/warehouse-service';
import { unwrap } from '../api/problem';
import { useCurrentUser } from '../auth/useCurrentUser';

const KEY = 'order-actor-names';
const STALE_TIME = 5 * 60_000;
const PAGE_SIZE = 100;
/** Beyond this the short ID stays: the search costs one request per staff member. */
const MAX_PAGES = 2;
const BATCH = 5;

export const shortUserId = (userId: string): string => `User ${userId.slice(0, 8)}`;

/**
 * Names for the user IDs of an order (the token `sub`), for managers and admins. The staff list
 * cannot be filtered by that ID and does not return it; only the detail of a member does. So members
 * are read one after another until every ID is found. Everyone else, and every ID that is not found,
 * gets the short ID.
 */
export function useStaffNames(userIds: string[]): (userId: string) => string {
  const token = useAuth().user?.access_token;
  const api = useMemo(() => createApiClient<paths>(() => token, window.location.origin), [token]);
  const client = useQueryClient();
  const roles = useCurrentUser()?.roles ?? [];
  const allowed = roles.includes('WAREHOUSE_MANAGER') || roles.includes('ADMIN');
  const wanted = [...new Set(userIds)].sort();

  const names = useQuery({
    queryKey: [KEY, wanted],
    enabled: allowed && wanted.length > 0,
    staleTime: STALE_TIME,
    retry: false,
    queryFn: async () => {
      const missing = new Set(wanted);
      const found: Record<string, string> = {};
      const read = async (staffMemberId: string) => {
        try {
          const member = await client.fetchQuery({
            queryKey: [KEY, 'member', staffMemberId],
            staleTime: STALE_TIME,
            queryFn: async () =>
              unwrap(
                await api.GET('/api/v1/staff-members/{staffMemberId}', {
                  params: { path: { staffMemberId } },
                }),
              ),
          });
          if (member.keycloakUserId && missing.delete(member.keycloakUserId)) {
            found[member.keycloakUserId] = `${member.firstName} ${member.lastName}`;
          }
        } catch {
          // a name is a convenience: the short ID is shown instead
        }
      };
      for (let page = 0, pages = 1; page < Math.min(pages, MAX_PAGES) && missing.size; page++) {
        const list = await client.fetchQuery({
          queryKey: [KEY, 'page', page],
          staleTime: STALE_TIME,
          queryFn: async () =>
            unwrap(
              await api.GET('/api/v1/staff-members', {
                params: { query: { page, size: PAGE_SIZE, sort: ['lastName,asc'] } },
              }),
            ),
        });
        pages = list.page.totalPages;
        for (let i = 0; i < list.content.length && missing.size; i += BATCH) {
          await Promise.all(list.content.slice(i, i + BATCH).map((member) => read(member.id)));
        }
      }
      return found;
    },
  });

  return (userId) => names.data?.[userId] ?? shortUserId(userId);
}
