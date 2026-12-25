import { codeOf } from '../api/outcome';
import { ApiError } from '../api/problem';

/**
 * The files that `INVALID_ATTACHMENT` names. `idsAt` gives the IDs that were sent under a path
 * prefix, such as `lines[0].` or the empty string.
 */
export function refusedFiles(
  error: unknown,
  idsAt: (prefix: string) => readonly string[] | undefined,
): string[] {
  if (!(error instanceof ApiError) || codeOf(error) !== 'INVALID_ATTACHMENT') return [];
  return (error.problem?.errors ?? []).flatMap(({ field }) => {
    const [, prefix, index] = /^(.*?)attachmentIds\[(\d+)\]$/.exec(field) ?? [];
    const id = prefix === undefined ? undefined : idsAt(prefix)?.[Number(index)];
    return id ? [id] : [];
  });
}
