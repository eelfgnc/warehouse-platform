package com.wfp.warehouse.common.security;

import com.wfp.warehouse.common.web.CorrelationContext;
import com.wfp.warehouse.common.web.CorrelationIdFilter;
import com.wfp.warehouse.common.web.UserContextLoggingFilter;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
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
                        // Service-to-service only (warehouse-service.md, TL-4): the backfill endpoints need the technical
                        // role. No use case of this service lets a forwarded user token in.
                        .requestMatchers("/internal/**").hasRole(Roles.SERVICE)
                        // Everything else is for warehouse staff: sellers have no access to any endpoint of this
                        // service, and a token without a platform role has none either. Finer checks are per endpoint.
                        .anyRequest().hasAnyRole(Roles.WAREHOUSE_WORKER, Roles.WAREHOUSE_MANAGER, Roles.ADMIN))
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
