import { notifications } from '@mantine/notifications';
import { useCallback, useEffect, useRef, useState } from 'react';
import { codeOf } from '../api/outcome';
import { ApiError } from '../api/problem';
import { errorMessage } from '../api/problemMessages';
import { useAttachmentApi } from './api';
import { displayName, fileProblem, MAX_FILES } from './rules';

export interface Upload {
  /** Also the `Idempotency-Key`: a retry gets back what the first attempt may have stored. */
  key: string;
  group: string;
  file: File;
  name: string;
  state: 'uploading' | 'done' | 'failed';
  id?: string;
  error?: string;
  retryable?: boolean;
  /** A later request refused this file: it cannot be used any more. */
  invalid?: boolean;
}

function failure(error: unknown): Pick<Upload, 'error' | 'retryable'> {
  const status = error instanceof ApiError ? error.httpStatus : undefined;
  if (status === 413) return { error: 'The file is too large: the limit is 10 MiB.' };
  if (status === 415) {
    return {
      error: 'This file type is not allowed. Only JPEG, PNG, WebP and PDF files can be added.',
    };
  }
  if (status === 422 || status === 403) {
    const violation = error instanceof ApiError ? error.problem?.errors?.[0]?.message : undefined;
    return { error: violation ? `The file ${violation}.` : errorMessage(error) };
  }
  return { error: errorMessage(error), retryable: true };
}

interface Options {
  /** Whose files these are; staff must name the seller, a seller leaves it out. */
  sellerId?: string;
  /** Per group. */
  max?: number;
}

/**
 * The files of a form that is not sent yet, in groups (for example one per line). They are uploaded
 * as they are chosen; the form sends their IDs. Files that are never sent are removed by the server.
 */
export function useAttachmentUploads({ sellerId, max = MAX_FILES }: Options = {}) {
  const api = useAttachmentApi();
  const [items, setItems] = useState<Upload[]>([]);
  // read by callbacks that must see the latest state at once
  const latest = useRef<Upload[]>([]);
  const running = useRef(new Map<string, AbortController>());
  /** Possibly part of a record already: detached, but never deleted. */
  const kept = useRef(new Set<string>());

  const change = useCallback((next: (list: Upload[]) => Upload[]) => {
    latest.current = next(latest.current);
    setItems(latest.current);
  }, []);
  const patch = (key: string, values: Partial<Upload>) =>
    change((list) => list.map((item) => (item.key === key ? { ...item, ...values } : item)));

  useEffect(() => {
    const uploads = running.current;
    return () => uploads.forEach((upload) => upload.abort());
  }, []);

  const discard = async (id: string, name: string) => {
    try {
      await api.remove(id);
    } catch (error) {
      if (error instanceof ApiError && error.httpStatus === 404) return;
      notifications.show({
        color: 'red',
        message:
          codeOf(error) === 'ATTACHMENT_LINKED'
            ? `${name}: ${errorMessage(error)}`
            : `${name} is not attached, but could not be deleted now. Unused files are deleted automatically.`,
      });
    }
  };

  const start = async ({ key, file, name }: Upload) => {
    const abort = new AbortController();
    running.current.set(key, abort);
    try {
      const { id } = await api.upload(file, sellerId, key, abort.signal);
      // cancelled after the server had stored it
      if (abort.signal.aborted) void discard(id, name);
      else patch(key, { state: 'done', id });
    } catch (error) {
      if (!abort.signal.aborted) patch(key, { state: 'failed', ...failure(error) });
    }
  };

  return {
    of: (group: string) => items.filter((item) => item.group === group),
    max,
    /** Returns why some of the files were not taken. */
    add: (group: string, files: readonly File[]): string[] => {
      const room = max - latest.current.filter((item) => item.group === group).length;
      const refused: string[] = [];
      const taken: Upload[] = [];
      let over = 0;
      for (const file of files) {
        const problem = fileProblem(file);
        if (problem) refused.push(problem);
        else if (taken.length >= room) over += 1;
        else {
          // a tablet calls every photo "image.jpg": each tile and its buttons need their own name
          const names = [...latest.current, ...taken].map((item) => item.name);
          const plain = displayName(file.name);
          let name = plain;
          for (let n = 2; names.includes(name); n += 1) name = `${plain} (${n})`;
          taken.push({ key: crypto.randomUUID(), group, file, name, state: 'uploading' });
        }
      }
      if (over > 0) {
        refused.push(
          `At most ${max} files: ${over} ${over === 1 ? 'file was' : 'files were'} not added.`,
        );
      }
      change((list) => [...list, ...taken]);
      taken.forEach((item) => void start(item));
      return refused;
    },
    retry: (key: string) => {
      const item = latest.current.find((i) => i.key === key);
      if (item?.state !== 'failed') return;
      patch(key, { state: 'uploading', error: undefined });
      void start(item);
    },
    /** Cancels a running upload, or removes a file and deletes it on the server. */
    remove: (key: string) => {
      const item = latest.current.find((i) => i.key === key);
      if (!item) return;
      running.current.get(key)?.abort();
      change((list) => list.filter((i) => i.key !== key));
      if (item.id && !kept.current.has(item.id)) void discard(item.id, item.name);
    },
    /** The IDs to send, in the order the files were chosen. */
    ids: (group: string): string[] =>
      latest.current.flatMap((item) => (item.group === group && item.id ? [item.id] : [])),
    /** Why the form must not be sent yet. */
    problem: (): string | undefined => {
      if (latest.current.some((i) => i.state === 'uploading')) {
        return 'Wait until the files are uploaded, or cancel them.';
      }
      if (latest.current.some((i) => i.state === 'failed')) {
        return 'Retry or remove the files that could not be uploaded.';
      }
      if (latest.current.some((i) => i.invalid)) {
        return 'Remove the files that cannot be used any more.';
      }
      return undefined;
    },
    hasFiles: useCallback(() => latest.current.length > 0, []),
    markInvalid: (ids: readonly string[]) =>
      change((list) =>
        list.map((item) => (item.id && ids.includes(item.id) ? { ...item, invalid: true } : item)),
      ),
    /** For a request whose outcome is not known: its files may be recorded. */
    keep: (ids: readonly string[]) => ids.forEach((id) => kept.current.add(id)),
  };
}

export type AttachmentUploads = ReturnType<typeof useAttachmentUploads>;
