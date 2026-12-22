import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import type { components } from '../api/generated/seller-service';
import { ApiError, unwrap } from '../api/problem';
import { useSellerApi } from '../applications/api';

export type OwnApplication = components['schemas']['OwnApplicationResponse'];
export type ApplicationInput = components['schemas']['SubmitApplicationRequest'];

const OWN_KEY = ['seller-applications', 'me'] as const;

/** UC-SELLER-002: the caller's latest application, or null when there is none yet. */
export function useOwnApplication() {
  const api = useSellerApi();
  return useQuery({
    queryKey: OWN_KEY,
    queryFn: async ({ signal }) => {
      try {
        return unwrap(await api.GET('/api/v1/seller-applications/me', { signal }));
      } catch (error) {
        if (error instanceof ApiError && error.problem?.code === 'RESOURCE_NOT_FOUND') return null;
        throw error;
      }
    },
  });
}

/** UC-SELLER-001 */
export function useSubmitApplication() {
  const api = useSellerApi();
  const client = useQueryClient();
  return useMutation({
    mutationFn: async ({ input, key }: { input: ApplicationInput; key: string }) =>
      unwrap(
        await api.POST('/api/v1/seller-applications', {
          params: { header: { 'Idempotency-Key': key } },
          body: input,
        }),
      ),
    onSuccess: async (application) => {
      await client.cancelQueries({ queryKey: OWN_KEY });
      client.setQueryData(OWN_KEY, application);
    },
  });
}

/** Loads the application again, e.g. after the server said that there already is one. */
export function useReloadOwnApplication() {
  const client = useQueryClient();
  return () => client.invalidateQueries({ queryKey: OWN_KEY });
}
