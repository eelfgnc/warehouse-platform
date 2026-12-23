import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useMemo } from 'react';
import { useAuth } from 'react-oidc-context';
import { createApiClient } from '../api/client';
import type { paths } from '../api/generated/seller-service';
import type { PageQuery } from '../api/paging';
import { unwrap } from '../api/problem';
import type { Application, ApplicationStatus } from './types';

export interface ApplicationListQuery extends PageQuery {
  status?: ApplicationStatus[];
  q?: string;
  submittedFrom?: string;
  submittedTo?: string;
}

const keys = {
  lists: ['seller-applications', 'list'] as const,
  detail: (id: string) => ['seller-applications', 'detail', id] as const,
};

/** While the seller account is being set up in the background, look for the result now and then. */
const PROVISIONING_POLL_MS = 10_000;

export function useSellerApi() {
  const token = useAuth().user?.access_token;
  // The generated paths already contain /api/v1.
  return useMemo(() => createApiClient<paths>(() => token, window.location.origin), [token]);
}

/** UC-SELLER-003 */
export function useApplications(query: ApplicationListQuery) {
  const api = useSellerApi();
  return useQuery({
    queryKey: [...keys.lists, query],
    queryFn: async ({ signal }) =>
      unwrap(await api.GET('/api/v1/seller-applications', { params: { query }, signal })),
    placeholderData: (previous) => previous,
  });
}

/** UC-SELLER-003 */
export function useApplication(id: string) {
  const api = useSellerApi();
  return useQuery({
    queryKey: keys.detail(id),
    queryFn: async ({ signal }) =>
      unwrap(
        await api.GET('/api/v1/seller-applications/{applicationId}', {
          params: { path: { applicationId: id } },
          signal,
        }),
      ),
    refetchInterval: (query) =>
      query.state.data?.provisioningStatus === 'PENDING' ? PROVISIONING_POLL_MS : false,
  });
}

/** Approves (UC-SELLER-004), or rejects with a `reason` (UC-SELLER-005), the version that was shown. */
export function useDecideApplication() {
  const api = useSellerApi();
  const client = useQueryClient();
  return useMutation({
    mutationFn: async ({ application, reason }: { application: Application; reason?: string }) => {
      const params = { path: { applicationId: application.id } };
      const { version } = application;
      return unwrap(
        reason === undefined
          ? await api.POST('/api/v1/seller-applications/{applicationId}/approve', {
              params,
              body: { version },
            })
          : await api.POST('/api/v1/seller-applications/{applicationId}/reject', {
              params,
              body: { reason, version },
            }),
      );
    },
    onSuccess: async (decided) => {
      // an answer still on its way was read before the decision and must not replace it
      await client.cancelQueries({ queryKey: keys.detail(decided.id) });
      client.setQueryData(keys.detail(decided.id), decided);
      void client.invalidateQueries({ queryKey: keys.lists });
    },
    // the application shown is probably outdated (decided by someone else): load the current one
    onError: (_error, { application }) => {
      void client.invalidateQueries({ queryKey: keys.detail(application.id) });
      void client.invalidateQueries({ queryKey: keys.lists });
    },
  });
}
