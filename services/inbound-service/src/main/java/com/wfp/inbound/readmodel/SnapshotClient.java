package com.wfp.inbound.readmodel;

import java.net.http.HttpClient;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.client.RestClient;

/** Reads the {@code /internal/v1/...} snapshot endpoints with the service's own token (role {@code SERVICE}, TL-4). */
@Component
class SnapshotClient {

    static final int PAGE_SIZE = 100;

    record Page<T>(List<T> content, Metadata page) {
        record Metadata(int totalPages) {
        }
    }

    private final RestClient http;
    private final BackfillProperties properties;

    SnapshotClient(RestClient.Builder builder, BackfillProperties properties) {
        var requests = new JdkClientHttpRequestFactory(HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(properties.connectTimeout()).build());
        requests.setReadTimeout(properties.readTimeout());
        this.http = builder.requestFactory(requests).build();
        this.properties = properties;
    }

    /** The token is fetched per page: a long backfill would outlive a single one. */
    <T> Page<T> page(String url, Instant updatedFrom, int page, ParameterizedTypeReference<Page<T>> type) {
        String from = updatedFrom == null ? "" : "&updatedFrom={from}";
        Page<T> answer = http.get()
                .uri(url + "?page={page}&size={size}" + from, page, PAGE_SIZE, updatedFrom)
                .headers(headers -> headers.setBearerAuth(token()))
                .retrieve().body(type);
        if (answer == null || answer.content() == null || answer.page() == null) {
            throw new IllegalStateException("Not a page of snapshots");
        }
        return answer;
    }

    private String token() {
        var form = new LinkedMultiValueMap<String, String>();
        form.add("grant_type", "client_credentials");
        form.add("client_id", properties.clientId());
        form.add("client_secret", properties.clientSecret());
        Map<String, Object> answer = http.post().uri(properties.tokenUri())
                .contentType(MediaType.APPLICATION_FORM_URLENCODED).body(form)
                .retrieve().body(new ParameterizedTypeReference<>() {
                });
        return Optional.ofNullable(answer).map(a -> (String) a.get("access_token"))
                .orElseThrow(() -> new IllegalStateException("The token response has no access_token"));
    }
}
