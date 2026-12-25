package com.wfp.fulfillment.attachment;

import com.wfp.fulfillment.common.error.ApiException;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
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
 * The reference validation of attachment-service (UC-ATTACHMENT-004), sent with the caller's own token (TL-25).
 * Timeouts follow ADR-0005. There is no retry: the user can simply try again.
 */
@Component
@Slf4j
public class AttachmentClient {

    interface Api {
        @PostExchange("/internal/v1/attachment-validations")
        List<Result> validate(@RequestBody Query query, @RequestHeader(HttpHeaders.AUTHORIZATION) String token);
    }

    record Query(UUID sellerId, Collection<UUID> attachmentIds) {
    }

    record Result(UUID attachmentId, Boolean valid) {
    }

    private final Api api;

    AttachmentClient(RestClient.Builder builder, @Value("${fulfillment.attachment.url}") String url,
                     @Value("${fulfillment.attachment.connect-timeout}") Duration connectTimeout,
                     @Value("${fulfillment.attachment.read-timeout}") Duration readTimeout) {
        var requests = new JdkClientHttpRequestFactory(HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1).connectTimeout(connectTimeout).build());
        requests.setReadTimeout(readTimeout);
        RestClient client = builder.baseUrl(url).requestFactory(requests).build();
        this.api = HttpServiceProxyFactory.builderFor(RestClientAdapter.create(client)).build().createClient(Api.class);
    }

    /**
     * The IDs that do not exist, are deleted or belong to another seller. Any answer that does not say this for every
     * ID is {@code 503 SERVICE_UNAVAILABLE}, so nothing is stored on a guess.
     */
    public Set<UUID> invalidIds(UUID sellerId, Set<UUID> ids) {
        try {
            List<Result> answer = api.validate(new Query(sellerId, ids), "Bearer " + callerToken());
            if (answer != null) {
                Map<UUID, Boolean> valid = answer.stream()
                        .filter(r -> Objects.nonNull(r) && r.attachmentId() != null && r.valid() != null)
                        .collect(Collectors.toMap(Result::attachmentId, Result::valid, Boolean::logicalAnd));
                if (valid.keySet().containsAll(ids)) {
                    return ids.stream().filter(id -> !valid.get(id)).collect(Collectors.toSet());
                }
            }
            log.warn("attachment-service did not answer for every attachment ID");
        } catch (RestClientException e) {
            log.warn("Attachment validation failed: {}", e.toString());
        }
        throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "SERVICE_UNAVAILABLE",
                "The photos cannot be checked at the moment. Try again later.");
    }

    private static String callerToken() {
        if (SecurityContextHolder.getContext().getAuthentication() instanceof JwtAuthenticationToken token) {
            return token.getToken().getTokenValue();
        }
        throw new IllegalStateException("There is no user token to forward");
    }
}
