import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useMemo } from 'react';
import { useAuth } from 'react-oidc-context';
import { createApiClient } from '../api/client';
import type { components, paths } from '../api/generated/warehouse-service';
import { unwrap } from '../api/problem';

export type Absence = Required<
  Pick<components['schemas']['AbsenceResponse'], 'id' | 'fromDate' | 'toDate' | 'createdAt'>
> &
  components['schemas']['AbsenceResponse'];
export type AbsenceInput = components['schemas']['CreateAbsenceRequest'];

export interface AbsenceQuery {
  page: number;
  size: number;
  sort: string[];
  from?: string;
  to?: string;
}

const keys = {
  own: ['absences', 'own-profile'] as const,
  member: (id: string) => ['absences', 'member', id] as const,
  list: (id: string, query: AbsenceQuery) => ['absences', 'member', id, query] as const,
};

function useAbsenceApi() {
  const token = useAuth().user?.access_token;
  // The generated paths already contain /api/v1.
  return useMemo(() => createApiClient<paths>(() => token, window.location.origin), [token]);
}

/** The caller's own staff record, the only way a worker learns their ID (UC-WAREHOUSE-011). */
export function useOwnStaffProfile() {
  const api = useAbsenceApi();
  return useQuery({
    queryKey: keys.own,
    queryFn: async ({ signal }) => unwrap(await api.GET('/api/v1/staff-members/me', { signal })),
  });
}

function useFetchAbsences(staffMemberId: string) {
  const api = useAbsenceApi();
  return async (query: AbsenceQuery, signal?: AbortSignal) => {
    const answer = unwrap(
      await api.GET('/api/v1/staff-members/{staffMemberId}/absences', {
        params: { path: { staffMemberId }, query },
        signal,
      }),
    );
    // the service always sends these fields; the generated type does not say so
    return { ...answer, content: answer.content as Absence[] };
  };
}

/** UC-WAREHOUSE-019 */
export function useAbsences(staffMemberId: string, query: AbsenceQuery) {
  const fetchAbsences = useFetchAbsences(staffMemberId);
  return useQuery({
    queryKey: keys.list(staffMemberId, query),
    queryFn: ({ signal }) => fetchAbsences(query, signal),
    placeholderData: (previous) => previous,
  });
}

/** The recorded absences that share a day with a refused one, wherever they are in the list. */
export function useOverlapping(staffMemberId: string, range: { from: string; to: string } | null) {
  const fetchAbsences = useFetchAbsences(staffMemberId);
  const query = { page: 0, size: 5, sort: ['fromDate,asc'], ...range };
  return useQuery({
    queryKey: keys.list(staffMemberId, query),
    queryFn: ({ signal }) => fetchAbsences(query, signal),
    enabled: range !== null,
  });
}

/** UC-WAREHOUSE-018 */
export function useRecordAbsence(staffMemberId: string) {
  const api = useAbsenceApi();
  const client = useQueryClient();
  return useMutation({
    mutationFn: async ({ input, key }: { input: AbsenceInput; key: string }) =>
      unwrap(
        await api.POST('/api/v1/staff-members/{staffMemberId}/absences', {
          params: { path: { staffMemberId }, header: { 'Idempotency-Key': key } },
          body: input,
        }),
      ),
    // the note is personal data: not kept once the dialog is gone
    gcTime: 0,
    // also after a failure: it may have been recorded all the same
    onSettled: () => void client.invalidateQueries({ queryKey: keys.member(staffMemberId) }),
  });
}

/** UC-WAREHOUSE-020 */
export function useRemoveAbsence(staffMemberId: string) {
  const api = useAbsenceApi();
  const client = useQueryClient();
  return useMutation({
    mutationFn: async (absenceId: string) => {
      unwrap(
        await api.DELETE('/api/v1/staff-members/{staffMemberId}/absences/{absenceId}', {
          params: { path: { staffMemberId, absenceId } },
        }),
      );
    },
    onSettled: () => void client.invalidateQueries({ queryKey: keys.member(staffMemberId) }),
  });
}
