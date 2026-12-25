import { useQuery } from '@tanstack/react-query';
import { useMemo } from 'react';
import { useAuth } from 'react-oidc-context';
import { createApiClient } from '../api/client';
import type { paths } from '../api/generated/attachment-service';
import { unwrap } from '../api/problem';

const keys = {
  metadata: (id: string) => ['attachments', id] as const,
  content: (id: string) => ['attachments', id, 'content'] as const,
};

/** UC-ATTACHMENT-001 to 003. */
export function useAttachmentApi() {
  const token = useAuth().user?.access_token;
  return useMemo(() => {
    // The generated paths already contain /api/v1.
    const api = createApiClient<paths>(() => token, window.location.origin);
    return {
      /** `sellerId` is for staff only; the same `key` returns what an earlier attempt stored. */
      upload: async (file: File, sellerId: string | undefined, key: string, signal: AbortSignal) =>
        unwrap(
          await api.POST('/api/v1/attachments', {
            params: { header: { 'Idempotency-Key': key } },
            // the generated type describes the part as a string
            body: { file: file as unknown as string, sellerId },
            bodySerializer: () => {
              const form = new FormData();
              form.append('file', file);
              if (sellerId) form.append('sellerId', sellerId);
              return form;
            },
            signal,
          }),
        ),
      remove: async (id: string) =>
        unwrap(
          await api.DELETE('/api/v1/attachments/{attachmentId}', {
            params: { path: { attachmentId: id } },
          }),
        ),
      metadata: async (id: string, signal: AbortSignal) =>
        unwrap(
          await api.GET('/api/v1/attachments/{attachmentId}', {
            params: { path: { attachmentId: id } },
            signal,
          }),
        ),
      content: async (id: string, signal?: AbortSignal): Promise<Blob> =>
        unwrap(
          await api.GET('/api/v1/attachments/{attachmentId}/content', {
            params: { path: { attachmentId: id } },
            parseAs: 'blob',
            signal,
          }),
        ) as unknown as Blob,
    };
  }, [token]);
}

export function useAttachment(id: string, enabled: boolean) {
  const api = useAttachmentApi();
  return useQuery({
    queryKey: keys.metadata(id),
    queryFn: ({ signal }) => api.metadata(id, signal),
    enabled,
  });
}

/** The bytes never change; they are freed soon after the last picture of them is gone. */
export function useAttachmentContent(id: string, enabled: boolean) {
  const api = useAttachmentApi();
  return useQuery({
    queryKey: keys.content(id),
    queryFn: ({ signal }) => api.content(id, signal),
    enabled,
    staleTime: Infinity,
    gcTime: 60_000,
  });
}
