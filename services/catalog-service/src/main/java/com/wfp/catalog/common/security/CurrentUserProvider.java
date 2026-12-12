package com.wfp.catalog.common.security;

import java.util.Optional;
import org.springframework.security.authentication.AuthenticationCredentialsNotFoundException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;

/** The one place that turns the security context into a {@link CurrentUser}. Inject it wherever the caller is needed. */
@Component
public class CurrentUserProvider {

    public Optional<CurrentUser> current() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication instanceof JwtAuthenticationToken token) {
            return Optional.of(JwtClaims.toCurrentUser(token.getToken()));
        }
        return Optional.empty();
    }

    /** The caller, or an authentication error (401) when there is none. */
    public CurrentUser require() {
        return current().orElseThrow(() -> new AuthenticationCredentialsNotFoundException("No authenticated user"));
    }
}
