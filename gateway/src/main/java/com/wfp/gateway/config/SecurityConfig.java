package com.wfp.gateway.config;

import com.wfp.gateway.web.AccessLogFilter;
import com.wfp.gateway.web.CorrelationContext;
import com.wfp.gateway.web.CorrelationIdFilter;
import com.wfp.gateway.web.EdgeHeaderFilter;
import com.wfp.gateway.web.RateLimitFilter;
import com.wfp.gateway.web.RequestSizeLimitFilter;
import java.time.Clock;
import java.util.List;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.security.web.session.DisableEncodeUrlFilter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;
import org.springframework.web.filter.CorsFilter;
import org.springframework.web.servlet.HandlerExceptionResolver;

/**
 * Edge security (ADR-0008, ADR-0009): the gateway validates the JWT (signature, expiry, issuer, audience
 * {@code gateway}) and rejects missing or invalid tokens with 401 problem details. It makes no role decisions;
 * every service authorizes for itself. The token is forwarded unchanged.
 */
@Configuration
public class SecurityConfig {

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http, GatewayProperties props,
                                            CorrelationContext correlation,
                                            AuthenticationEntryPoint entryPoint,
                                            AccessDeniedHandler accessDeniedHandler,
                                            @Qualifier("handlerExceptionResolver") HandlerExceptionResolver resolver)
            throws Exception {
        http.csrf(AbstractHttpConfigurer::disable)
                .cors(Customizer.withDefaults())
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(HttpMethod.OPTIONS, "/**").permitAll()
                        .requestMatchers(HttpMethod.GET, "/actuator/health/**", "/actuator/info",
                                "/actuator/prometheus").permitAll()
                        .anyRequest().authenticated())
                .oauth2ResourceServer(oauth -> oauth
                        .jwt(Customizer.withDefaults())
                        .authenticationEntryPoint(entryPoint)
                        .accessDeniedHandler(accessDeniedHandler))
                .exceptionHandling(e -> e.authenticationEntryPoint(entryPoint)
                        .accessDeniedHandler(accessDeniedHandler))
                .addFilterBefore(new CorrelationIdFilter(correlation), DisableEncodeUrlFilter.class)
                .addFilterAfter(new AccessLogFilter(), CorrelationIdFilter.class)
                .addFilterAfter(new RequestSizeLimitFilter(props.maxRequestSize().toBytes(), resolver),
                        CorsFilter.class);
        if (props.rateLimit().enabled()) {
            http.addFilterAfter(new RateLimitFilter(props.rateLimit().requestsPerMinute(), Clock.systemUTC(),
                    resolver), BearerTokenAuthenticationFilter.class);
        }
        return http.build();
    }

    /** Drops client-supplied trace and identity headers before tracing starts (see {@link EdgeHeaderFilter}). */
    @Bean
    FilterRegistrationBean<EdgeHeaderFilter> edgeHeaderFilter() {
        FilterRegistrationBean<EdgeHeaderFilter> registration = new FilterRegistrationBean<>(new EdgeHeaderFilter());
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE);
        return registration;
    }

    /** Allowed origins come from configuration (the local frontend origin by default). */
    @Bean
    CorsConfigurationSource corsConfigurationSource(GatewayProperties props) {
        CorsConfiguration config = new CorsConfiguration();
        config.setAllowedOrigins(props.cors().allowedOrigins());
        config.setAllowedMethods(List.of("GET", "POST", "PUT", "DELETE", "OPTIONS"));
        config.setAllowedHeaders(List.of("Authorization", "Content-Type", "Idempotency-Key", "If-Match",
                "X-Correlation-Id", "traceparent"));
        config.setExposedHeaders(List.of("X-Correlation-Id", "Location", "ETag", "Retry-After"));
        config.setMaxAge(3600L);
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", config);
        return source;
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
