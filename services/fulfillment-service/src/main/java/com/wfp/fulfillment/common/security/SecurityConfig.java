package com.wfp.fulfillment.common.security;

import com.wfp.fulfillment.common.web.CorrelationContext;
import com.wfp.fulfillment.common.web.CorrelationIdFilter;
import com.wfp.fulfillment.common.web.UserContextLoggingFilter;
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
                        // Also checked by URL, so that a wrong role is 403 even with a body that does not validate.
                        .requestMatchers(HttpMethod.POST, "/api/v1/fulfillment-orders/*/cancel")
                        .hasRole(Roles.SELLER)
                        .requestMatchers(HttpMethod.POST, "/api/v1/ops/fulfillment-orders/*/cancel",
                                "/api/v1/ops/fulfillment-orders/*/correct-tracking")
                        .hasAnyRole(Roles.WAREHOUSE_MANAGER, Roles.ADMIN)
                        .requestMatchers(HttpMethod.GET, "/api/v1/ops/fulfillment-orders",
                                "/api/v1/ops/fulfillment-orders/*")
                        .hasAnyRole(Roles.WAREHOUSE_WORKER, Roles.WAREHOUSE_MANAGER, Roles.ADMIN)
                        .anyRequest().authenticated())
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
