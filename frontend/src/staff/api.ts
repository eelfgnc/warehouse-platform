import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useMemo } from 'react';
import { useAuth } from 'react-oidc-context';
import { createApiClient } from '../api/client';
import type { paths } from '../api/generated/warehouse-service';
import { ApiError, unwrap } from '../api/problem';
import type { CreatedStaff, StaffInput, StaffRole, StaffStatus } from './types';

export interface StaffQuery {
  page: number;
  size: number;
  sort: string[];
  role?: StaffRole[];
  status?: StaffStatus[];
  warehouseId?: string;
  q?: string;
}

const keys = {
  all: ['staff'] as const,
  list: (query: StaffQuery) => ['staff', 'list', query] as const,
  detail: (id: string) => ['staff', 'detail', id] as const,
};

function useStaffApi() {
  const token = useAuth().user?.access_token;
  // The generated paths already contain /api/v1.
  return useMemo(() => createApiClient<paths>(() => token, window.location.origin), [token]);
}

/** UC-WAREHOUSE-011 */
export function useStaffList(query: StaffQuery) {
  const api = useStaffApi();
  return useQuery({
    queryKey: keys.list(query),
    queryFn: async ({ signal }) =>
      unwrap(await api.GET('/api/v1/staff-members', { params: { query }, signal })),
    placeholderData: (previous) => previous,
  });
}

export function useStaffMember(id: string) {
  const api = useStaffApi();
  return useQuery({
    queryKey: keys.detail(id),
    queryFn: async ({ signal }) =>
      unwrap(
        await api.GET('/api/v1/staff-members/{staffMemberId}', {
          params: { path: { staffMemberId: id } },
          signal,
        }),
      ),
  });
}

export interface CreateStaffVariables {
  input: StaffInput;
  key: string;
  /**
   * Receives the one-time password. It is handed over this way so that it never becomes part of the
   * data of the mutation, which TanStack Query keeps in its cache (UC-WAREHOUSE-010 BR-4).
   */
  takePassword: (password: string) => void;
}

/** UC-WAREHOUSE-010 */
export function useCreateStaffMember() {
  const api = useStaffApi();
  const client = useQueryClient();
  return useMutation({
    mutationFn: async ({
      input,
      key,
      takePassword,
    }: CreateStaffVariables): Promise<CreatedStaff> => {
      try {
        const { temporaryPassword, ...member } = unwrap(
          await api.POST('/api/v1/staff-members', {
            params: { header: { 'Idempotency-Key': key } },
            body: input,
          }),
        );
        if (temporaryPassword) takePassword(temporaryPassword);
        return member;
      } catch (error) {
        if (error instanceof ApiError) throw error;
        // the message of a parse error can quote the answer, and with it the password: no `cause`
        // eslint-disable-next-line preserve-caught-error
        throw new TypeError('The answer could not be read');
      }
    },
    // also after a failure: the member may have been saved all the same
    onSettled: () => void client.invalidateQueries({ queryKey: keys.all }),
  });
}
