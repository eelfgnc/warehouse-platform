import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useMemo } from 'react';
import { useAuth } from 'react-oidc-context';
import { createApiClient } from '../api/client';
import type { paths } from '../api/generated/inventory-service';
import { unwrap } from '../api/problem';
import type { DisposalInput, LotListQuery } from './types';

const keys = {
  lists: ['quarantine-lots', 'ops', 'list'] as const,
  list: (query: LotListQuery) => ['quarantine-lots', 'ops', 'list', query] as const,
  detail: (id: string) => ['quarantine-lots', 'ops', 'detail', id] as const,
};

function useInventoryApi() {
  const token = useAuth().user?.access_token;
  // The generated paths already contain /api/v1.
  return useMemo(() => createApiClient<paths>(() => token, window.location.origin), [token]);
}

/** UC-INVENTORY-005, staff list. */
export function useLots(query: LotListQuery) {
  const api = useInventoryApi();
  return useQuery({
    queryKey: keys.list(query),
    queryFn: async ({ signal }) =>
      unwrap(await api.GET('/api/v1/ops/quarantine-lots', { params: { query }, signal })),
    placeholderData: (previous) => previous,
  });
}

/** UC-INVENTORY-005, staff detail. */
export function useLot(id: string) {
  const api = useInventoryApi();
  return useQuery({
    queryKey: keys.detail(id),
    queryFn: async ({ signal }) =>
      unwrap(
        await api.GET('/api/v1/ops/quarantine-lots/{lotId}', {
          params: { path: { lotId: id } },
          signal,
        }),
      ),
  });
}

/** UC-INVENTORY-007. The key belongs to one content, see `RecordDisposalAction`. */
export function useRecordDisposal(id: string) {
  const api = useInventoryApi();
  const client = useQueryClient();
  const reloadLists = () => void client.invalidateQueries({ queryKey: keys.lists });
  return useMutation({
    mutationFn: async ({ input, key }: { input: DisposalInput; key: string }) =>
      unwrap(
        await api.POST('/api/v1/ops/quarantine-lots/{lotId}/record-disposal', {
          params: { path: { lotId: id }, header: { 'Idempotency-Key': key } },
          body: input,
        }),
      ),
    onSuccess: async (lot) => {
      // a read that is still running may carry the state before the disposal
      await client.cancelQueries({ queryKey: keys.detail(id) });
      client.setQueryData(keys.detail(id), lot);
      reloadLists();
    },
    // changed by someone else, or by this very request whose answer was lost: read it again
    onError: () => {
      void client.invalidateQueries({ queryKey: keys.detail(id) });
      reloadLists();
    },
  });
}
