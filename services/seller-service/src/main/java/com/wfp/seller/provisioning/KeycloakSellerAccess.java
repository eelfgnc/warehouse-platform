package com.wfp.seller.provisioning;

import com.wfp.seller.common.security.Roles;
import java.net.http.HttpClient;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

/**
 * Keycloak Admin API calls of the client {@code seller-provisioning}. It only ever writes the attribute
 * {@code seller_id} and the role {@code SELLER} of the given user (UC-SELLER-006 BR-4, BR-5).
 */
@Component
class KeycloakSellerAccess implements SellerAccessGranter {

    private static final ParameterizedTypeReference<Map<String, Object>> JSON_OBJECT = new ParameterizedTypeReference<>() {
    };
    private static final ParameterizedTypeReference<List<Map<String, Object>>> JSON_OBJECTS = new ParameterizedTypeReference<>() {
    };
    private static final String SELLER_ID = "seller_id";

    private final RestClient http;
    private final ProvisioningProperties properties;

    KeycloakSellerAccess(RestClient.Builder builder, ProvisioningProperties properties) {
        var requests = new JdkClientHttpRequestFactory(HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(properties.connectTimeout()).build());
        requests.setReadTimeout(properties.readTimeout());
        this.http = builder.baseUrl(properties.keycloakUrl()).requestFactory(requests).build();
        this.properties = properties;
    }

    @Override
    public void grant(UUID keycloakUserId, UUID sellerId) {
        String token = "Bearer " + call("get a token", this::token);
        String realm = properties.realm();
        // PUT replaces the user, so everything Keycloak returned is sent back with only the one attribute changed
        Map<String, Object> user = new HashMap<>(call("read the user", () -> http.get()
                .uri("/admin/realms/{realm}/users/{id}", realm, keycloakUserId)
                .header(HttpHeaders.AUTHORIZATION, token).retrieve().body(JSON_OBJECT)));
        Map<String, Object> attributes = new HashMap<>();
        if (user.get("attributes") instanceof Map<?, ?> existing) {
            existing.forEach((name, value) -> attributes.put(String.valueOf(name), value));
        }
        attributes.put(SELLER_ID, List.of(sellerId.toString()));
        user.put("attributes", attributes);
        call("set seller_id", () -> http.put().uri("/admin/realms/{realm}/users/{id}", realm, keycloakUserId)
                .header(HttpHeaders.AUTHORIZATION, token).contentType(MediaType.APPLICATION_JSON).body(user)
                .retrieve().toBodilessEntity());

        mapSellerRole(token, realm, keycloakUserId);
    }

    /**
     * The client may not read the realm's roles, so the role representation comes from the roles it can still map to
     * this user, which by its permissions is at most {@code SELLER}. A role that is not offered must already be mapped.
     */
    private void mapSellerRole(String token, String realm, UUID keycloakUserId) {
        String mappings = "/admin/realms/{realm}/users/{id}/role-mappings/realm";
        var available = call("read the role", () -> http.get().uri(mappings + "/available", realm, keycloakUserId)
                .header(HttpHeaders.AUTHORIZATION, token).retrieve().body(JSON_OBJECTS));
        var role = available.stream().filter(KeycloakSellerAccess::isSeller).findFirst();
        if (role.isPresent()) {
            call("map the role", () -> http.post().uri(mappings, realm, keycloakUserId)
                    .header(HttpHeaders.AUTHORIZATION, token).contentType(MediaType.APPLICATION_JSON)
                    .body(List.of(role.get())).retrieve().toBodilessEntity());
            return;
        }
        var mapped = call("read the mapped roles", () -> http.get().uri(mappings, realm, keycloakUserId)
                .header(HttpHeaders.AUTHORIZATION, token).retrieve().body(JSON_OBJECTS));
        if (mapped.stream().noneMatch(KeycloakSellerAccess::isSeller)) {
            throw new ProvisioningException("Keycloak does not offer the role (read the role)");
        }
    }

    private static boolean isSeller(Map<String, Object> role) {
        return Roles.SELLER.equals(role.get("name"));
    }

    private String token() {
        var form = new LinkedMultiValueMap<String, String>();
        form.add("grant_type", "client_credentials");
        Map<String, Object> answer = http.post()
                .uri("/realms/{realm}/protocol/openid-connect/token", properties.realm())
                // in the header, not in the body: the HTTP client writes bodies to its debug log
                .headers(headers -> headers.setBasicAuth(properties.clientId(), properties.clientSecret()))
                .contentType(MediaType.APPLICATION_FORM_URLENCODED).body(form).retrieve().body(JSON_OBJECT);
        return answer == null ? null : (String) answer.get("access_token");
    }

    /** The reason names the step and the status or exception type only: response bodies and URLs stay out of it. */
    private static <T> T call(String step, Supplier<T> request) {
        T result;
        try {
            result = request.get();
        } catch (RestClientResponseException e) {
            throw new ProvisioningException("Keycloak answered " + e.getStatusCode().value() + " (" + step + ")");
        } catch (RestClientException e) {
            Throwable cause = e.getMostSpecificCause();
            throw new ProvisioningException("Keycloak call failed: " + cause.getClass().getSimpleName() + " (" + step + ")");
        }
        if (result == null) {
            throw new ProvisioningException("Keycloak sent an empty answer (" + step + ")");
        }
        return result;
    }
}
