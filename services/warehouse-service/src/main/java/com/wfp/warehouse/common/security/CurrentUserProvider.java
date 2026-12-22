package com.wfp.warehouse.common.security;

import java.util.Optional;
import org.springframework.security.authentication.AuthenticationCredentialsNotFoundException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

/** The one place that turns the security context into a {@link CurrentUser}. Inject it wherever the caller is needed. */
@Component
public class CurrentUserProvider {

    public Optional<CurrentUser> current() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication instanceof CurrentUserAuthentication token) {
            return Optional.of(token.currentUser());
        }
        return Optional.empty();
    }

    /** The caller, or an authentication error (401) when there is none. */
    public CurrentUser require() {
        return current().orElseThrow(() -> new AuthenticationCredentialsNotFoundException("No authenticated user"));
    }

    /** The caller's raw token, only for forwarding it to another service of the platform (ADR-0008). */
    public String requireToken() {
        if (SecurityContextHolder.getContext().getAuthentication() instanceof CurrentUserAuthentication token) {
            return token.getToken().getTokenValue();
        }
        throw new AuthenticationCredentialsNotFoundException("No authenticated user");
    }
}
