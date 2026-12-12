package com.wfp.catalog.common.security;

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
}
