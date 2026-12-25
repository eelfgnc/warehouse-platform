import { shortUserId, useStaffNames } from '../orders/staffNames';
import type { AuditEntry } from './api';
import { humanize } from './labels';

const SYSTEM_PREFIX = 'system:';
const STAFF_ROLES = ['WAREHOUSE_WORKER', 'WAREHOUSE_MANAGER'];

export interface Actor {
  name: string;
  /** The roles the actor had when it acted. */
  roles: string;
}

/**
 * Who acted. Only staff members can be found by name, so other users (sellers, admins, deleted
 * accounts) are told apart by their short ID and their roles; services name themselves.
 */
export function useActors(entries: AuditEntry[]): (entry: AuditEntry) => Actor {
  // the search costs requests: only for those who can be found
  const staffName = useStaffNames(
    entries
      .filter((e) => e.actorRoles.some((role) => STAFF_ROLES.includes(role)))
      .map((e) => e.actorId),
  );
  return (entry) => {
    const roles = entry.actorRoles.map(humanize).join(', ');
    if (entry.actorId.startsWith(SYSTEM_PREFIX)) {
      return { name: `System (${entry.actorId.slice(SYSTEM_PREFIX.length)})`, roles };
    }
    const staff = entry.actorRoles.some((role) => STAFF_ROLES.includes(role));
    return {
      name: staff ? staffName(entry.actorId) : shortUserId(entry.actorId),
      roles: roles || 'No platform role',
    };
  };
}
