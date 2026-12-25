import { useQuery } from '@tanstack/react-query';
import { useMemo } from 'react';
import { useAuth } from 'react-oidc-context';
import { createApiClient } from '../api/client';
import type { components, paths } from '../api/generated/activity-service';
import type { PageQuery } from '../api/paging';
import { unwrap } from '../api/problem';

/** `details` is free-form; the document only says "object", which generates an object without keys. */
export type AuditEntry = Omit<components['schemas']['AuditEntryResponse'], 'details'> & {
  details: Record<string, unknown>;
};
export type AuditQuery = PageQuery &
  NonNullable<paths['/api/v1/ops/audit-entries']['get']['parameters']['query']>;

const keys = {
  list: (query: AuditQuery) => ['audit', 'list', query] as const,
  detail: (id: string) => ['audit', 'detail', id] as const,
};

function useActivityApi() {
  const token = useAuth().user?.access_token;
  // The generated paths already contain /api/v1.
  return useMemo(() => createApiClient<paths>(() => token, window.location.origin), [token]);
}

/** UC-ACTIVITY-003 */
export function useAuditEntries(query: AuditQuery) {
  const api = useActivityApi();
  return useQuery({
    queryKey: keys.list(query),
    queryFn: async ({ signal }) => {
      const page = unwrap(
        await api.GET('/api/v1/ops/audit-entries', { params: { query }, signal }),
      );
      return page as Omit<typeof page, 'content'> & { content: AuditEntry[] };
    },
    placeholderData: (previous) => previous,
  });
}

/** UC-ACTIVITY-003 */
export function useAuditEntry(id: string | undefined) {
  const api = useActivityApi();
  return useQuery({
    queryKey: keys.detail(id ?? ''),
    enabled: id !== undefined,
    queryFn: async ({ signal }) =>
      unwrap(
        await api.GET('/api/v1/ops/audit-entries/{entryId}', {
          params: { path: { entryId: id as string } },
          signal,
        }),
      ) as AuditEntry,
  });
}
