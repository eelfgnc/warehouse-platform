package com.wfp.activity.common.security;

import com.wfp.activity.common.web.CorrelationContext;
import com.wfp.activity.common.web.CorrelationIdFilter;
import com.wfp.activity.common.web.UserContextLoggingFilter;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.authorization.AuthenticatedAuthorizationManager;
import org.springframework.security.authorization.AuthorityAuthorizationManager;
import org.springframework.security.authorization.AuthorizationManagers;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.session.DisableEncodeUrlFilter;
import org.springframework.web.servlet.HandlerExceptionResolver;

/**
 * Resource server (ADR-0008): stateless, JWT validated against the Keycloak issuer. Fine-grained
 * authorization is done per endpoint with {@code @PreAuthorize}. 401/403 are rendered by the same
 * {@code GlobalExceptionHandler} as every other error, so they are problem details too.
 */
@Configuration
@EnableMethodSecurity
public class SecurityConfig {

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http, CorrelationContext correlation,
                                            CurrentUserProvider currentUser,
                                            AuthenticationEntryPoint entryPoint,
                                            AccessDeniedHandler accessDeniedHandler) {
        http.csrf(AbstractHttpConfigurer::disable)
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(HttpMethod.GET, "/actuator/health/**", "/actuator/info",
                                "/actuator/prometheus", "/v3/api-docs/**").permitAll()
                        // Staff audit views: managers (warehouse scope checked in the feature code) and admins.
                        // Workers have no audit access (activity-service.md).
                        .requestMatchers("/api/v1/ops/**").hasAnyRole(Roles.WAREHOUSE_MANAGER, Roles.ADMIN)
                        // Seller view of the audit log: sellers only, staff use the ops view.
                        .requestMatchers("/api/v1/audit-entries/**").hasRole(Roles.SELLER)
                        // Notifications: every user, also one without a role (TL-10, UC-ACTIVITY-007). Only the technical
                        // role is not a user. The audience is filtered in the feature code.
                        .requestMatchers("/api/v1/notifications/**").access(AuthorizationManagers.allOf(
                                AuthenticatedAuthorizationManager.authenticated(),
                                AuthorizationManagers.not(AuthorityAuthorizationManager.hasRole(Roles.SERVICE))))
                        // No endpoint for other services exists. The first one opens its path for SERVICE here.
                        .requestMatchers("/internal/**").denyAll()
                        // Everything else needs a user role of the platform.
                        .anyRequest().hasAnyRole(Roles.SELLER, Roles.WAREHOUSE_WORKER, Roles.WAREHOUSE_MANAGER,
                                Roles.ADMIN))
                .oauth2ResourceServer(oauth -> oauth
                        .jwt(jwt -> jwt.jwtAuthenticationConverter(new JwtAuthConverter()))
                        .authenticationEntryPoint(entryPoint)
                        .accessDeniedHandler(accessDeniedHandler))
                .exceptionHandling(e -> e.authenticationEntryPoint(entryPoint)
                        .accessDeniedHandler(accessDeniedHandler))
                .addFilterBefore(new CorrelationIdFilter(correlation), DisableEncodeUrlFilter.class)
                .addFilterAfter(new UserContextLoggingFilter(currentUser), BearerTokenAuthenticationFilter.class);
        return http.build();
    }

    @Bean
    AuthenticationEntryPoint problemAuthenticationEntryPoint(
            @Qualifier("handlerExceptionResolver") HandlerExceptionResolver resolver) {
        return (request, response, ex) -> resolver.resolveException(request, response, null, ex);
    }

    @Bean
    AccessDeniedHandler problemAccessDeniedHandler(
            @Qualifier("handlerExceptionResolver") HandlerExceptionResolver resolver) {
        return (request, response, ex) -> resolver.resolveException(request, response, null, ex);
    }
}
