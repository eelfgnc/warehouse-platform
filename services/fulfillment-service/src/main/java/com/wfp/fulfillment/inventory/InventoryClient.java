package com.wfp.fulfillment.inventory;

import com.wfp.fulfillment.common.error.ApiException;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.support.RestClientAdapter;
import org.springframework.web.service.annotation.PostExchange;
import org.springframework.web.service.invoker.HttpServiceProxyFactory;

/**
 * The availability pre-check of inventory-service (UC-INVENTORY-011), sent with the caller's own token. Timeouts follow
 * ADR-0005. There is no retry: the user can simply try again.
 */
@Component
@Slf4j
public class InventoryClient {

    public record Line(UUID productId, int quantity) {
    }

    /** {@code reason}: INSUFFICIENT_STOCK, NOT_IN_SINGLE_WAREHOUSE or PRODUCT_INACTIVE (TL-32). */
    public record Shortage(UUID productId, Integer requested, Long availableTotal, String reason) {
    }

    interface Api {
        @PostExchange("/internal/v1/availability-checks")
        Answer check(@RequestBody Query query, @RequestHeader(HttpHeaders.AUTHORIZATION) String token);
    }

    record Query(UUID sellerId, String recipientCountry, List<Line> lines) {
    }

    record Answer(Boolean fulfillable, List<Shortage> shortages) {
    }

    private final Api api;

    InventoryClient(RestClient.Builder builder, @Value("${fulfillment.inventory.url}") String url,
                    @Value("${fulfillment.inventory.connect-timeout}") Duration connectTimeout,
                    @Value("${fulfillment.inventory.read-timeout}") Duration readTimeout) {
        var requests = new JdkClientHttpRequestFactory(HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1).connectTimeout(connectTimeout).build());
        requests.setReadTimeout(readTimeout);
        RestClient client = builder.baseUrl(url).requestFactory(requests).build();
        this.api = HttpServiceProxyFactory.builderFor(RestClientAdapter.create(client)).build().createClient(Api.class);
    }

    /**
     * The products that keep one warehouse from shipping all lines; empty if the order can be shipped. Any answer that
     * does not say this clearly is {@code 503 SERVICE_UNAVAILABLE}, so no order is accepted or refused on a guess.
     */
    public List<Shortage> shortages(UUID sellerId, String recipientCountry, List<Line> lines) {
        try {
            Answer answer = api.check(new Query(sellerId, recipientCountry, lines), "Bearer " + callerToken());
            if (answer != null && answer.fulfillable() != null) {
                List<Shortage> shortages = answer.shortages() == null ? List.of() : answer.shortages();
                Set<UUID> ordered = lines.stream().map(Line::productId).collect(Collectors.toSet());
                if (answer.fulfillable() == shortages.isEmpty() && shortages.stream().allMatch(s -> s != null
                        && ordered.contains(s.productId()) && s.requested() != null && s.availableTotal() != null
                        && s.reason() != null)) {
                    return shortages;
                }
            }
            log.warn("inventory-service gave an unusable availability answer");
        } catch (RestClientException e) {
            log.warn("Availability check failed: {}", e.toString());
        }
        throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "SERVICE_UNAVAILABLE",
                "The stock cannot be checked at the moment. Try again later.");
    }

    private static String callerToken() {
        if (SecurityContextHolder.getContext().getAuthentication() instanceof JwtAuthenticationToken token) {
            return token.getToken().getTokenValue();
        }
        throw new IllegalStateException("There is no user token to forward");
    }
}
