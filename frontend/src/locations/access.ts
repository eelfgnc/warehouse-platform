import { useCurrentUser } from '../auth/useCurrentUser';
import { LOCATION_MANAGERS } from './paths';

/** Workers only read locations. The UI only hides; the backend enforces. */
export function useCanMaintainLocations(): boolean {
  const roles = useCurrentUser()?.roles ?? [];
  return LOCATION_MANAGERS.some((role) => roles.includes(role));
}
