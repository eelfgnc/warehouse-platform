package com.wfp.warehouse.common.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.AuthenticationCredentialsNotFoundException;
import org.springframework.security.core.context.SecurityContextHolder;

class CurrentUserTest {

    private static CurrentUser user(String... roles) {
        return new CurrentUser(UUID.randomUUID(), UUID.randomUUID(), Set.of(roles), Set.of());
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void adminWinsOverSellerRole() {
        assertThat(user(Roles.SELLER).isSeller()).isTrue();
        assertThat(user(Roles.SELLER, Roles.ADMIN).isSeller()).isFalse();
        assertThat(user(Roles.SELLER, Roles.ADMIN).isStaff()).isTrue();
    }

    @Test
    void staffRoles() {
        assertThat(user(Roles.WAREHOUSE_WORKER).isStaff()).isTrue();
        assertThat(user(Roles.WAREHOUSE_MANAGER).isStaff()).isTrue();
        assertThat(user(Roles.SELLER).isStaff()).isFalse();
    }

    @Test
    void noAuthentication_meansNoUser() {
        var provider = new CurrentUserProvider();
        assertThat(provider.current()).isEmpty();
        assertThatThrownBy(provider::require).isInstanceOf(AuthenticationCredentialsNotFoundException.class);
    }

    @Test
    void serviceRole() {
        assertThat(user(Roles.SERVICE).isService()).isTrue();
        assertThat(user(Roles.SELLER).isService()).isFalse();
    }

    @Test
    void requireSellerId_rejectsMissingClaim() {
        var withId = user(Roles.SELLER);
        assertThat(withId.requireSellerId()).isEqualTo(withId.sellerId());
        var without = new CurrentUser(UUID.randomUUID(), null, Set.of(Roles.SELLER), Set.of());
        assertThatThrownBy(without::requireSellerId).isInstanceOf(org.springframework.security.access.AccessDeniedException.class);
    }

    @Test
    void warehouseScope_isDenyByDefault() {
        UUID w1 = UUID.randomUUID();
        UUID w2 = UUID.randomUUID();
        var one = WarehouseScope.of(Set.of(w1));
        assertThat(one.canAccess(w1)).isTrue();
        assertThat(one.canAccess(w2)).isFalse();
        assertThat(one.intersect(Set.of(w1, w2))).containsExactly(w1);
        assertThat(WarehouseScope.NONE.canAccess(w1)).isFalse();
        assertThat(WarehouseScope.NONE.intersect(Set.of(w1))).isEmpty();
        assertThat(WarehouseScope.UNRESTRICTED.canAccess(w1)).isTrue();
        assertThat(WarehouseScope.UNRESTRICTED.intersect(Set.of(w1))).containsExactly(w1);
    }

    @Test
    void emptyScopeIsNotUnrestricted() {
        assertThat(WarehouseScope.of(Set.of()).isUnrestricted()).isFalse();
        assertThat(WarehouseScope.of(Set.of()).isNone()).isTrue();
    }
}
