package com.wfp.inbound.common.security;

import com.wfp.inbound.common.web.CorrelationContext;
import com.wfp.inbound.common.web.CorrelationIdFilter;
import com.wfp.inbound.common.web.UserContextLoggingFilter;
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
                        // Staff views (api-conventions section 2, inbound-service.md): warehouse staff only. The
                        // warehouse scope of each shipment is checked in the feature code (ADR-0017).
                        .requestMatchers("/api/v1/ops/**")
                        .hasAnyRole(Roles.WAREHOUSE_WORKER, Roles.WAREHOUSE_MANAGER, Roles.ADMIN)
                        // Seller views: the owning seller, and ADMIN (read only; writes are limited per endpoint).
                        // Workers and managers use the staff views.
                        .requestMatchers("/api/v1/inbound-shipments/**").hasAnyRole(Roles.SELLER, Roles.ADMIN)
                        // No endpoint for other services exists. The first one opens its path for SERVICE here.
                        .requestMatchers("/internal/**").denyAll()
                        // Everything else needs a user role of the platform. Finer checks are per endpoint.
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
