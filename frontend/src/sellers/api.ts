import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useMemo } from 'react';
import { useAuth } from 'react-oidc-context';
import { createApiClient } from '../api/client';
import type { paths } from '../api/generated/seller-service';
import type { PageQuery } from '../api/paging';
import { unwrap } from '../api/problem';
import type { ProvisioningStatus, Seller, SellerInput } from './types';

export interface SellerListQuery extends PageQuery {
  q?: string;
  provisioningStatus?: ProvisioningStatus[];
}

const keys = {
  lists: ['sellers', 'list'] as const,
  detail: (id: string) => ['sellers', 'detail', id] as const,
};

/** While the sync runs in the background, look for its result now and then. */
const PROVISIONING_POLL_MS = 10_000;

function useSellerApi() {
  const token = useAuth().user?.access_token;
  // The generated paths already contain /api/v1.
  return useMemo(() => createApiClient<paths>(() => token, window.location.origin), [token]);
}

/** UC-SELLER-007 */
export function useSellers(query: SellerListQuery) {
  const api = useSellerApi();
  return useQuery({
    queryKey: [...keys.lists, query],
    queryFn: async ({ signal }) =>
      unwrap(await api.GET('/api/v1/sellers', { params: { query }, signal })),
    placeholderData: (previous) => previous,
  });
}

/** UC-SELLER-007 */
export function useSeller(id: string) {
  const api = useSellerApi();
  return useQuery({
    queryKey: keys.detail(id),
    queryFn: async ({ signal }) =>
      unwrap(
        await api.GET('/api/v1/sellers/{sellerId}', { params: { path: { sellerId: id } }, signal }),
      ),
    refetchInterval: (query) =>
      query.state.data?.provisioningStatus === 'PENDING' ? PROVISIONING_POLL_MS : false,
  });
}

/** Shows the returned seller at once; the list shows its name and status too. */
function useStoreSeller() {
  const client = useQueryClient();
  return async (seller: Seller) => {
    // an answer still on its way was read before the change and must not replace it
    await client.cancelQueries({ queryKey: keys.detail(seller.id) });
    client.setQueryData(keys.detail(seller.id), seller);
    void client.invalidateQueries({ queryKey: keys.lists });
  };
}

/** After a failure the seller shown may be outdated, or the change may have happened all the same. */
function useReloadSeller(id: string) {
  const client = useQueryClient();
  return () => {
    void client.invalidateQueries({ queryKey: keys.detail(id) });
    void client.invalidateQueries({ queryKey: keys.lists });
  };
}

/** UC-SELLER-009 */
export function useUpdateSeller(id: string) {
  const api = useSellerApi();
  return useMutation({
    mutationFn: async (body: SellerInput) =>
      unwrap(
        await api.PUT('/api/v1/sellers/{sellerId}', { params: { path: { sellerId: id } }, body }),
      ),
    onSuccess: useStoreSeller(),
    onError: useReloadSeller(id),
  });
}

/** UC-SELLER-006, the Admin's manual retry. */
export function useRetryProvisioning(id: string) {
  const api = useSellerApi();
  const store = useStoreSeller();
  const reload = useReloadSeller(id);
  return useMutation({
    mutationFn: async (key: string) =>
      unwrap(
        await api.POST('/api/v1/sellers/{sellerId}/retry-provisioning', {
          params: { path: { sellerId: id }, header: { 'Idempotency-Key': key } },
        }),
      ),
    onSuccess: async (seller) => {
      await store(seller);
      // a repeated key is answered with the stored, possibly old, seller
      reload();
    },
    onError: reload,
  });
}
