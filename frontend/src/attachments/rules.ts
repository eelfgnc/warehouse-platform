import type { UploaderRole } from './types';

/** UC-ATTACHMENT-001 BR-1 and BR-2; the server checks the bytes again. */
export const IMAGE_TYPES: readonly string[] = ['image/jpeg', 'image/png', 'image/webp'];
export const FILE_TYPES: readonly string[] = [...IMAGE_TYPES, 'application/pdf'];
export const MAX_BYTES = 10 * 1024 * 1024;
/** TL-12: at most 10 photos per inspection line, adjustment and packing. */
export const MAX_FILES = 10;

const EXTENSIONS: Partial<Record<string, string[]>> = {
  'image/jpeg': ['jpg', 'jpeg'],
  'image/png': ['png'],
  'image/webp': ['webp'],
  'application/pdf': ['pdf'],
};

/** File names come from users: nothing that hides or reorders text is shown. */
export const displayName = (name: string) => name.replace(/[\p{Cc}\p{Cf}]/gu, '').trim() || 'file';

/** The name a download gets: its extension must not promise another kind of file. */
export function downloadName(name: string, type: string): string {
  const clean = displayName(name).replace(/[/\\]/g, '_');
  const extensions = EXTENSIONS[type];
  if (!extensions) return `${clean}.bin`;
  const ends = extensions.some((extension) => clean.toLowerCase().endsWith(`.${extension}`));
  return ends ? clean : `${clean}.${extensions[0]}`;
}

const megabytes = (bytes: number) => (Math.ceil((bytes / 1024 / 1024) * 10) / 10).toFixed(1);

/** Why a chosen file is not uploaded at all. */
export function fileProblem(file: File): string | undefined {
  const name = displayName(file.name);
  if (!FILE_TYPES.includes(file.type)) {
    return `${name}: only JPEG, PNG, WebP and PDF files can be added.`;
  }
  if (file.size === 0) return `${name}: the file is empty.`;
  if (file.size > MAX_BYTES) {
    return `${name}: the file has ${megabytes(file.size)} MiB, the limit is 10 MiB.`;
  }
  return undefined;
}

const ROLES: Record<UploaderRole, string> = {
  SELLER: 'Seller',
  WAREHOUSE_WORKER: 'Warehouse worker',
  WAREHOUSE_MANAGER: 'Warehouse manager',
  ADMIN: 'Administrator',
};

/** Only the role of an uploader is ever shown, never a person (UC-ATTACHMENT-002 BR-1). */
export const uploaderLabel = (role: UploaderRole): string => ROLES[role] ?? role;
