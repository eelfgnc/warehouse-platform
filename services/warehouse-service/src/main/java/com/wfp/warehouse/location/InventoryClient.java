package com.wfp.warehouse.location;

import com.wfp.warehouse.common.error.ApiException;
import com.wfp.warehouse.common.security.CurrentUserProvider;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.support.RestClientAdapter;
import org.springframework.web.service.annotation.GetExchange;
import org.springframework.web.service.invoker.HttpServiceProxyFactory;

/**
 * The occupancy query of inventory-service (UC-INVENTORY-020), sent with the caller's own token. Timeouts follow
 * ADR-0005. There is no retry: the call runs inside the caller's transaction, and the user can simply try again.
 */
@Component
class InventoryClient {

    private static final Logger log = LoggerFactory.getLogger(InventoryClient.class);

    interface Api {
        @GetExchange("/internal/v1/locations/{locationId}/occupancy")
        Occupancy occupancy(@PathVariable UUID locationId, @RequestHeader(HttpHeaders.AUTHORIZATION) String token);
    }

    /** {@code occupied} is an object type: a response without it must not count as "empty". */
    record Occupancy(Boolean occupied, long stockItemCount, long inventoryUnitCount, long quarantineLotCount) {
    }

    private final Api api;
    private final CurrentUserProvider currentUser;

    InventoryClient(RestClient.Builder builder, CurrentUserProvider currentUser,
                    @Value("${warehouse.inventory.url}") String url,
                    @Value("${warehouse.inventory.connect-timeout}") Duration connectTimeout,
                    @Value("${warehouse.inventory.read-timeout}") Duration readTimeout) {
        var requests = new JdkClientHttpRequestFactory(HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1).connectTimeout(connectTimeout).build());
        requests.setReadTimeout(readTimeout);
        RestClient client = builder.baseUrl(url).requestFactory(requests).build();
        this.api = HttpServiceProxyFactory.builderFor(RestClientAdapter.create(client)).build().createClient(Api.class);
        this.currentUser = currentUser;
    }

    /** Any answer other than a clear yes or no is {@code 503 SERVICE_UNAVAILABLE}, so nothing is changed on a guess. */
    Occupancy occupancy(UUID locationId) {
        try {
            Occupancy answer = api.occupancy(locationId, "Bearer " + currentUser.requireToken());
            if (answer != null && answer.occupied() != null) {
                return answer;
            }
            log.warn("Occupancy response of inventory-service for location {} has no 'occupied' field", locationId);
        } catch (RestClientException e) {
            log.warn("Occupancy check of location {} failed: {}", locationId, e.toString());
        }
        throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "SERVICE_UNAVAILABLE",
                "The stock of the location cannot be checked at the moment. Try again later.");
    }
}
