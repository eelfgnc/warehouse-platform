import { useEffect, type RefObject } from 'react';

/**
 * A scanner types wherever the focus is. After a tap beside the fields, or on a button, its
 * characters would be lost and its Enter would press that button: they go to the first of these
 * fields that is on the screen.
 */
export function useScannerFocus(
  first: RefObject<HTMLInputElement | null>,
  second?: RefObject<HTMLInputElement | null>,
) {
  useEffect(() => {
    const redirect = (event: KeyboardEvent) => {
      const target = event.target as HTMLElement;
      if (event.key.length !== 1 || event.key === ' ') return;
      if (event.ctrlKey || event.metaKey || event.altKey) return;
      if (target.closest('input, textarea, select, [role="dialog"]')) return;
      (first.current ?? second?.current)?.focus();
    };
    document.addEventListener('keydown', redirect);
    return () => document.removeEventListener('keydown', redirect);
  }, [first, second]);
}
