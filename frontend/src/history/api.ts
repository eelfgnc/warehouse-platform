import { useQuery } from '@tanstack/react-query';
import { useMemo } from 'react';
import { useAuth } from 'react-oidc-context';
import { createApiClient } from '../api/client';
import type { components, operations, paths } from '../api/generated/activity-service';
import { unwrap } from '../api/problem';

export type HistoryEntry = components['schemas']['SellerAuditEntryResponse'];
export type HistoryQuery = NonNullable<operations['listAuditEntries']['parameters']['query']>;

/** UC-ACTIVITY-002: the seller-visible audit entries of the caller's own data. */
export function useHistory(query: HistoryQuery) {
  const token = useAuth().user?.access_token;
  // The generated paths already contain /api/v1.
  const api = useMemo(() => createApiClient<paths>(() => token, window.location.origin), [token]);
  return useQuery({
    queryKey: ['seller-history', query],
    queryFn: async ({ signal }) =>
      unwrap(await api.GET('/api/v1/audit-entries', { params: { query }, signal })),
    placeholderData: (previous) => previous,
  });
}
