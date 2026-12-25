import { downloadName, FILE_TYPES } from './rules';

/**
 * Saves bytes as a file. They are never opened in the app's origin: a type outside the allowed ones,
 * such as HTML or SVG, is saved as plain data.
 */
export function saveFile(blob: Blob, fileName: string): void {
  const type = FILE_TYPES.includes(blob.type) ? blob.type : 'application/octet-stream';
  const url = URL.createObjectURL(new Blob([blob], { type }));
  const link = document.createElement('a');
  link.href = url;
  link.download = downloadName(fileName, type);
  link.click();
  // released once the browser has had time to take the bytes over
  setTimeout(() => URL.revokeObjectURL(url), 10_000);
}
