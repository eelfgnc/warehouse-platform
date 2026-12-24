package com.wfp.activity.notification;

import com.wfp.activity.common.security.CurrentUser;
import com.wfp.activity.common.security.Roles;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * The audience keys of a caller (UC-ACTIVITY-007 step 1, BR-1): the only thing that decides which notifications
 * are theirs. They match the generated column {@code notification.audience_key}. {@code ADMIN} is not unrestricted
 * here (BR-2), so {@link CurrentUser#warehouseScope()} is deliberately not used.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class AudienceKeys {

    private static final Set<String> STAFF_ROLES = Set.of(Roles.WAREHOUSE_WORKER, Roles.WAREHOUSE_MANAGER);

    /** Never empty: every caller has at least {@code U:<sub>} (TL-10). */
    static List<String> of(CurrentUser user) {
        Stream<String> own = Stream.of("U:" + user.userId());
        Stream<String> seller = user.hasRole(Roles.SELLER) && user.sellerId() != null
                ? Stream.of("S:" + user.sellerId()) : Stream.of();
        Stream<String> roles = user.roles().stream().map(role -> "R:" + role);
        Stream<String> warehouseRoles = user.roles().stream().filter(STAFF_ROLES::contains)
                .flatMap(role -> user.warehouseIds().stream().map(id -> "WR:" + id + ":" + role));
        return Stream.of(own, seller, roles, warehouseRoles).flatMap(keys -> keys).toList();
    }
}
