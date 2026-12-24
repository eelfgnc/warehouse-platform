import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import type { components } from '../api/generated/seller-service';
import { unwrap } from '../api/problem';
import { useSellerApi } from '../applications/api';

export type Profile = components['schemas']['OwnSellerResponse'];
export type ProfileInput = components['schemas']['UpdateOwnSellerRequest'];

const KEY = ['seller-profile', 'me'] as const;

/** UC-SELLER-008 */
export function useProfile() {
  const api = useSellerApi();
  return useQuery({
    queryKey: KEY,
    queryFn: async ({ signal }) => unwrap(await api.GET('/api/v1/sellers/me', { signal })),
  });
}

/** UC-SELLER-008 */
export function useUpdateProfile() {
  const api = useSellerApi();
  const client = useQueryClient();
  return useMutation({
    mutationFn: async (input: ProfileInput) =>
      unwrap(await api.PUT('/api/v1/sellers/me', { body: input })),
    onSuccess: async (profile) => {
      // a read that started before the save must not put the old version back
      await client.cancelQueries({ queryKey: KEY });
      client.setQueryData(KEY, profile);
    },
  });
}
