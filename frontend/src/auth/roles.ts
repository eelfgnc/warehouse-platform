export const ROLES = ['SELLER', 'WAREHOUSE_WORKER', 'WAREHOUSE_MANAGER', 'ADMIN'] as const;
export type Role = (typeof ROLES)[number];

export type AreaId = 'seller' | 'warehouse' | 'manager' | 'admin';

export interface Area {
  id: AreaId;
  label: string;
  path: string;
  /** Roles that may enter the area. The UI hides; the backend enforces (ADR-0008). */
  roles: readonly Role[];
  /** Finished screens of the area, shown below it in the navigation. */
  screens?: readonly { label: string; path: string }[];
}

// Role -> area mapping. ADMIN wins if several roles are held (ADR-0017).
export const AREAS: readonly Area[] = [
  {
    id: 'admin',
    label: 'Admin',
    path: '/admin',
    roles: ['ADMIN'],
    // opens the queue of applications that wait for a decision
    screens: [
      { label: 'Seller applications', path: '/admin/seller-applications?status=PENDING' },
      { label: 'Sellers', path: '/admin/sellers' },
      { label: 'Warehouses', path: '/admin/warehouses' },
      { label: 'Staff', path: '/admin/staff' },
    ],
  },
  {
    id: 'manager',
    label: 'Warehouse manager',
    path: '/warehouse/manager',
    roles: ['WAREHOUSE_MANAGER', 'ADMIN'],
    screens: [
      { label: 'Staff', path: '/warehouse/manager/staff' },
      { label: 'Audit log', path: '/warehouse/manager/audit-log' },
    ],
  },
  {
    id: 'warehouse',
    label: 'Warehouse',
    path: '/warehouse',
    roles: ['WAREHOUSE_WORKER', 'WAREHOUSE_MANAGER', 'ADMIN'],
    screens: [
      { label: 'Tasks', path: '/warehouse/tasks' },
      { label: 'Inbound shipments', path: '/warehouse/inbound-shipments' },
      { label: 'Orders', path: '/warehouse/orders' },
      { label: 'Stock', path: '/warehouse/stock' },
      { label: 'Products', path: '/warehouse/products' },
      { label: 'Sellers', path: '/warehouse/sellers' },
      { label: 'Locations', path: '/warehouse/locations' },
      { label: 'My absences', path: '/warehouse/absences' },
    ],
  },
  {
    id: 'seller',
    label: 'Seller',
    path: '/seller',
    roles: ['SELLER'],
    screens: [
      { label: 'Products', path: '/seller/products' },
      { label: 'Inbound shipments', path: '/seller/inbound-shipments' },
      { label: 'Orders', path: '/seller/orders' },
      { label: 'Stock', path: '/seller/stock' },
      { label: 'Company profile', path: '/seller/profile' },
    ],
  },
];

// Highest privilege first; decides the landing area.
const PRECEDENCE: readonly Role[] = ['ADMIN', 'WAREHOUSE_MANAGER', 'WAREHOUSE_WORKER', 'SELLER'];

const LANDING: Record<Role, string> = {
  ADMIN: '/admin',
  WAREHOUSE_MANAGER: '/warehouse/manager',
  WAREHOUSE_WORKER: '/warehouse',
  SELLER: '/seller',
};

export function isKnownRole(value: unknown): value is Role {
  return typeof value === 'string' && (ROLES as readonly string[]).includes(value);
}

export function knownRoles(claim: unknown): Role[] {
  return Array.isArray(claim) ? claim.filter(isKnownRole) : [];
}

export function landingPath(roles: readonly Role[]): string | null {
  const top = PRECEDENCE.find((r) => roles.includes(r));
  return top ? LANDING[top] : null;
}

export function areasFor(roles: readonly Role[]): Area[] {
  return AREAS.filter((a) => a.roles.some((r) => roles.includes(r)));
}
