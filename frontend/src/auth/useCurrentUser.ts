import { useAuth } from 'react-oidc-context';
import { decodeJwtPayload } from './jwt';
import { knownRoles, type Role } from './roles';

export interface CurrentUser {
  name: string;
  roles: Role[];
  sellerId?: string;
  warehouseIds: string[];
  accessToken: string;
}

/** Current user derived from the access token claims (`roles`, `seller_id`, `warehouse_ids`). */
export function useCurrentUser(): CurrentUser | null {
  const { user } = useAuth();
  if (!user) return null;
  const claims = decodeJwtPayload(user.access_token);
  const profile = user.profile;
  return {
    name: profile.name ?? profile.preferred_username ?? profile.sub,
    roles: knownRoles(claims.roles),
    sellerId: typeof claims.seller_id === 'string' ? claims.seller_id : undefined,
    warehouseIds: Array.isArray(claims.warehouse_ids)
      ? claims.warehouse_ids.filter((x): x is string => typeof x === 'string')
      : [],
    accessToken: user.access_token,
  };
}
