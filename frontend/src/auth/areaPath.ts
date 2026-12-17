import { useLocation } from 'react-router-dom';

/** True for `/warehouse` and `/warehouse/...` only; `/warehouse-foo` is not a warehouse screen. */
export function isWarehousePath(pathname: string): boolean {
  return pathname === '/warehouse' || pathname.startsWith('/warehouse/');
}

/** Warehouse screens are tablet-first: larger controls, at least 44 px (ADR-0010, ADR-0016). */
export function useTouchMode(): boolean {
  return isWarehousePath(useLocation().pathname);
}
