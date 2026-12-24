package com.wfp.activity.notification;

import static org.assertj.core.api.Assertions.assertThat;

import com.wfp.activity.common.security.CurrentUser;
import com.wfp.activity.common.security.Roles;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** UC-ACTIVITY-007 step 1, BR-1, BR-2, TL-10. */
class AudienceKeysTest {

    private final UUID user = UUID.randomUUID();
    private final UUID seller = UUID.randomUUID();
    private final UUID warehouseA = UUID.randomUUID();
    private final UUID warehouseB = UUID.randomUUID();

    private List<String> keys(Set<String> roles, UUID sellerId, Set<UUID> warehouses) {
        return AudienceKeys.of(new CurrentUser(user, sellerId, roles, warehouses));
    }

    @Test
    void roleless_hasOnlyTheUserKey_whateverOtherClaimsTheTokenCarries() {
        assertThat(keys(Set.of(), seller, Set.of(warehouseA))).containsExactly("U:" + user);
    }

    @Test
    void seller_hasUserSellerAndRoleKey() {
        assertThat(keys(Set.of(Roles.SELLER), seller, Set.of()))
                .containsExactlyInAnyOrder("U:" + user, "S:" + seller, "R:SELLER");
    }

    @Test
    void sellerRoleWithoutSellerId_hasNoSellerKey() {
        assertThat(keys(Set.of(Roles.SELLER, Roles.ADMIN), null, Set.of()))
                .containsExactlyInAnyOrder("U:" + user, "R:SELLER", "R:ADMIN");
    }

    @Test
    void staffRoles_getOneKeyPerWarehouseAndRole() {
        assertThat(keys(Set.of(Roles.WAREHOUSE_MANAGER, Roles.WAREHOUSE_WORKER), null, Set.of(warehouseA, warehouseB)))
                .containsExactlyInAnyOrder("U:" + user, "R:WAREHOUSE_MANAGER", "R:WAREHOUSE_WORKER",
                        "WR:" + warehouseA + ":WAREHOUSE_MANAGER", "WR:" + warehouseB + ":WAREHOUSE_MANAGER",
                        "WR:" + warehouseA + ":WAREHOUSE_WORKER", "WR:" + warehouseB + ":WAREHOUSE_WORKER");
    }

    @Test
    void staffWithoutWarehouses_hasNoWarehouseKey() {
        assertThat(keys(Set.of(Roles.WAREHOUSE_WORKER), null, Set.of()))
                .containsExactlyInAnyOrder("U:" + user, "R:WAREHOUSE_WORKER");
    }

    @Test
    void admin_isNotUnrestricted_andHasNoWarehouseKeyWithoutAStaffRole() {
        assertThat(keys(Set.of(Roles.ADMIN), null, Set.of(warehouseA)))
                .containsExactlyInAnyOrder("U:" + user, "R:ADMIN");
    }
}
