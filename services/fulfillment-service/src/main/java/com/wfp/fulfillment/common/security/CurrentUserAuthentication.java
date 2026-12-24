package com.wfp.fulfillment.common.security;

import java.util.Collection;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

/** A validated JWT together with the {@link CurrentUser} parsed from it once, during authentication. */
public class CurrentUserAuthentication extends JwtAuthenticationToken {

    private final transient CurrentUser currentUser;

    CurrentUserAuthentication(Jwt jwt, Collection<? extends GrantedAuthority> authorities, CurrentUser currentUser) {
        super(jwt, authorities, currentUser.userId().toString());
        this.currentUser = currentUser;
    }

    public CurrentUser currentUser() {
        return currentUser;
    }
}
