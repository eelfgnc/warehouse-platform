package com.wfp.warehouse.staff;

import java.net.URI;
import java.net.http.HttpClient;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

/**
 * Keycloak Admin API calls of the client {@code warehouse-provisioning}. It writes only users that carry this
 * service's marker (UC-WAREHOUSE-010 BR-3, BR-5) and maps only the two staff roles. Keycloak lets the client map no
 * other role and gives it no right to read the realm (ADR-0017 B1, infra/README.md).
 */
@Component
@EnableConfigurationProperties(KeycloakStaffProperties.class)
class KeycloakStaffAccess implements StaffIdentityProvider {

    /** The admin-only user attribute that holds the staff member ID (ADR-0017 B2, infra/README.md). */
    static final String MARKER = "staff_record_id";
    private static final String WAREHOUSE_IDS = "warehouse_ids";

    private static final ParameterizedTypeReference<Map<String, Object>> JSON_OBJECT = new ParameterizedTypeReference<>() {
    };
    private static final ParameterizedTypeReference<List<Map<String, Object>>> JSON_OBJECTS = new ParameterizedTypeReference<>() {
    };

    private final RestClient http;
    private final KeycloakStaffProperties properties;

    KeycloakStaffAccess(RestClient.Builder builder, KeycloakStaffProperties properties) {
        var requests = new JdkClientHttpRequestFactory(HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(properties.connectTimeout()).build());
        requests.setReadTimeout(properties.readTimeout());
        this.http = builder.baseUrl(properties.keycloakUrl()).requestFactory(requests).build();
        this.properties = properties;
    }

    /** A password credential. {@code toString} hides it from the debug log of the HTTP client. */
    record Credential(String type, String value, boolean temporary) {
        @Override
        public String toString() {
            return "Credential[hidden]";
        }
    }

    @Override
    public UUID provision(Account account, String temporaryPassword) {
        String token = "Bearer " + call("get a token", this::token);
        deleteLeftovers(token, account);
        Optional<Map<String, Object>> existing = findByUsername(token, account.username());
        UUID userId = existing.isPresent()
                ? link(token, account, existing.get())
                : create(token, account);
        setPassword(token, userId, temporaryPassword);
        mapRole(token, userId, account.role());
        return userId;
    }

    @Override
    public void resetPassword(UUID keycloakUserId, UUID staffMemberId, String temporaryPassword) {
        String token = "Bearer " + call("get a token", this::token);
        requireMarker(attributesOf(read(token, keycloakUserId)), staffMemberId);
        // the password first: whoever signs in between the two calls needs the new one
        setPassword(token, keycloakUserId, temporaryPassword);
        logOut(token, keycloakUserId);
    }

    /**
     * The e-mail address is written last and on its own: if another account has it, everything that controls access
     * (enabled, sessions, role, warehouses) has already reached Keycloak.
     */
    @Override
    public void sync(UUID keycloakUserId, Account account, boolean enabled) {
        try {
            push(keycloakUserId, account, enabled);
        } catch (Refused e) {
            // 4xx answers are named by their status (UC-WAREHOUSE-017 E1), so a missing right shows as HTTP_403
            throw e.status >= 500 ? e : new IdentityProviderException("HTTP_" + e.status, e.getMessage());
        }
    }

    private void push(UUID userId, Account account, boolean enabled) {
        String token = "Bearer " + call("get a token", this::token);
        Map<String, Object> user = read(token, userId);
        Map<String, Object> attributes = attributesOf(user);
        requireMarker(attributes, account.staffMemberId());
        attributes.put(WAREHOUSE_IDS, warehouseIds(account));
        // PUT replaces the user, so what Keycloak returned is sent back; without the required actions, or one that the
        // user has just completed could come back
        Map<String, Object> update = new HashMap<>(user);
        update.remove("requiredActions");
        update.put("firstName", account.firstName());
        update.put("lastName", account.lastName());
        update.put("enabled", enabled);
        update.put("attributes", attributes);
        put(token, userId, update);
        if (!enabled) {
            logOut(token, userId);
        }
        mapRole(token, userId, account.role());
        if (!account.email().equals(user.get("email"))) {
            update.put("email", account.email());
            try {
                put(token, userId, update);
            } catch (Conflict e) {
                throw new IdentityProviderException(IdentityProviderException.EMAIL_TAKEN,
                        "The e-mail address belongs to another Keycloak account");
            }
        }
    }

    private Map<String, Object> read(String token, UUID userId) {
        return call("read the user", () -> http.get()
                .uri("/admin/realms/{realm}/users/{id}", properties.realm(), userId)
                .header(HttpHeaders.AUTHORIZATION, token).retrieve().body(JSON_OBJECT));
    }

    private void setPassword(String token, UUID userId, String temporaryPassword) {
        call("set the password", () -> http.put()
                .uri("/admin/realms/{realm}/users/{id}/reset-password", properties.realm(), userId)
                .header(HttpHeaders.AUTHORIZATION, token).contentType(MediaType.APPLICATION_JSON)
                .body(new Credential("password", temporaryPassword, true))
                .retrieve().toBodilessEntity());
    }

    private void logOut(String token, UUID userId) {
        call("log out the sessions", () -> http.post()
                .uri("/admin/realms/{realm}/users/{id}/logout", properties.realm(), userId)
                .header(HttpHeaders.AUTHORIZATION, token).retrieve().toBodilessEntity());
    }

    /**
     * A creation that failed after Keycloak made the user leaves it behind, enabled and with a password nobody was
     * given. If the username was corrected since, no lookup by name finds it, and it would keep the e-mail address.
     * It was never linked, so it is deleted. Only users with this member's marker are touched.
     */
    private void deleteLeftovers(String token, Account account) {
        String query = MARKER + ":" + account.staffMemberId();
        var marked = call("look up the accounts of the staff member", () -> http.get()
                .uri("/admin/realms/{realm}/users?q={query}&briefRepresentation=false", properties.realm(), query)
                .header(HttpHeaders.AUTHORIZATION, token).retrieve().body(JSON_OBJECTS));
        for (Map<String, Object> user : marked) {
            if (carriesMarker(attributesOf(user), account.staffMemberId())
                    && !account.username().equalsIgnoreCase(String.valueOf(user.get("username")))) {
                call("delete the left over user", () -> http.delete()
                        .uri("/admin/realms/{realm}/users/{id}", properties.realm(), user.get("id"))
                        .header(HttpHeaders.AUTHORIZATION, token).retrieve().toBodilessEntity());
            }
        }
    }

    private void put(String token, UUID userId, Map<String, Object> user) {
        call("update the user", () -> http.put()
                .uri("/admin/realms/{realm}/users/{id}", properties.realm(), userId)
                .header(HttpHeaders.AUTHORIZATION, token).contentType(MediaType.APPLICATION_JSON).body(user)
                .retrieve().toBodilessEntity());
    }

    private static Map<String, Object> attributesOf(Map<String, Object> user) {
        Map<String, Object> attributes = new HashMap<>();
        if (user.get("attributes") instanceof Map<?, ?> current) {
            current.forEach((name, value) -> attributes.put(String.valueOf(name), value));
        }
        return attributes;
    }

    private static boolean carriesMarker(Map<String, Object> attributes, UUID staffMemberId) {
        return List.of(staffMemberId.toString()).equals(attributes.get(MARKER));
    }

    private static void requireMarker(Map<String, Object> attributes, UUID staffMemberId) {
        if (!carriesMarker(attributes, staffMemberId)) {
            throw unavailable("The linked Keycloak user does not carry the marker of this staff member");
        }
    }

    private Optional<Map<String, Object>> findByUsername(String token, String username) {
        return call("look up the username", () -> http.get()
                .uri("/admin/realms/{realm}/users?username={username}&exact=true", properties.realm(), username)
                .header(HttpHeaders.AUTHORIZATION, token).retrieve().body(JSON_OBJECTS)).stream().findFirst();
    }

    /** A user with the username exists: it is ours only if it carries the marker with this staff member's ID. */
    private UUID link(String token, Account account, Map<String, Object> user) {
        Map<String, Object> attributes = attributesOf(user);
        if (!carriesMarker(attributes, account.staffMemberId())) {
            throw new IdentityProviderException(IdentityProviderException.USERNAME_TAKEN,
                    "The username belongs to another Keycloak account");
        }
        UUID userId = UUID.fromString(String.valueOf(user.get("id")));
        // PUT replaces the user, so what Keycloak returned is sent back with the current data of the record
        Map<String, Object> update = new HashMap<>(user);
        attributes.put(WAREHOUSE_IDS, warehouseIds(account));
        update.put("firstName", account.firstName());
        update.put("lastName", account.lastName());
        update.put("email", account.email());
        update.put("enabled", true);
        update.put("attributes", attributes);
        try {
            put(token, userId, update);
        } catch (Conflict e) {
            throw new IdentityProviderException(IdentityProviderException.EMAIL_TAKEN,
                    "The e-mail address belongs to another Keycloak account");
        }
        return userId;
    }

    private UUID create(String token, Account account) {
        Map<String, Object> user = Map.of("username", account.username(), "firstName", account.firstName(),
                "lastName", account.lastName(), "email", account.email(), "enabled", true,
                "attributes", Map.of(MARKER, List.of(account.staffMemberId().toString()),
                        WAREHOUSE_IDS, warehouseIds(account)));
        URI location;
        try {
            location = call("create the user", () -> http.post()
                    .uri("/admin/realms/{realm}/users", properties.realm())
                    .header(HttpHeaders.AUTHORIZATION, token).contentType(MediaType.APPLICATION_JSON).body(user)
                    .retrieve().toBodilessEntity()).getHeaders().getLocation();
        } catch (Conflict e) {
            return afterConflict(token, account, e);
        }
        if (location == null) {
            throw unavailable("Keycloak sent no user ID (create the user)");
        }
        String path = location.getPath();
        return UUID.fromString(path.substring(path.lastIndexOf('/') + 1));
    }

    /** Keycloak refused the new user as a duplicate: of the username or of the e-mail address. */
    private UUID afterConflict(String token, Account account, Conflict conflict) {
        Optional<Map<String, Object>> byUsername = findByUsername(token, account.username());
        if (byUsername.isPresent()) {
            return link(token, account, byUsername.get());
        }
        boolean emailUsed = !call("look up the e-mail address", () -> http.get()
                .uri("/admin/realms/{realm}/users?email={email}&exact=true", properties.realm(), account.email())
                .header(HttpHeaders.AUTHORIZATION, token).retrieve().body(JSON_OBJECTS)).isEmpty();
        if (emailUsed) {
            throw new IdentityProviderException(IdentityProviderException.EMAIL_TAKEN,
                    "The e-mail address belongs to another Keycloak account");
        }
        throw unavailable(conflict.getMessage());
    }

    /**
     * The client may not read the realm's roles, so the role representation comes from the roles it can still map to
     * this user. A role that is not offered must already be mapped. A linked user loses the other staff
     * role, which it has if the record was corrected after a failed attempt.
     */
    private void mapRole(String token, UUID userId, StaffRole role) {
        String mappings = "/admin/realms/{realm}/users/{id}/role-mappings/realm";
        var mapped = call("read the mapped roles", () -> http.get().uri(mappings, properties.realm(), userId)
                .header(HttpHeaders.AUTHORIZATION, token).retrieve().body(JSON_OBJECTS));
        for (StaffRole other : StaffRole.values()) {
            var unwanted = other == role ? Optional.<Map<String, Object>>empty() : named(mapped, other);
            if (unwanted.isPresent()) {
                call("remove the old role", () -> http.method(HttpMethod.DELETE)
                        .uri(mappings, properties.realm(), userId)
                        .header(HttpHeaders.AUTHORIZATION, token).contentType(MediaType.APPLICATION_JSON)
                        .body(List.of(unwanted.get())).retrieve().toBodilessEntity());
            }
        }
        if (named(mapped, role).isPresent()) {
            return;
        }
        var available = call("read the role", () -> http.get()
                .uri(mappings + "/available", properties.realm(), userId)
                .header(HttpHeaders.AUTHORIZATION, token).retrieve().body(JSON_OBJECTS));
        var representation = named(available, role)
                .orElseThrow(() -> unavailable("Keycloak does not offer the role (read the role)"));
        call("map the role", () -> http.post().uri(mappings, properties.realm(), userId)
                .header(HttpHeaders.AUTHORIZATION, token).contentType(MediaType.APPLICATION_JSON)
                .body(List.of(representation)).retrieve().toBodilessEntity());
    }

    private static Optional<Map<String, Object>> named(List<Map<String, Object>> roles, StaffRole role) {
        return roles.stream().filter(r -> role.name().equals(r.get("name"))).findFirst();
    }

    private static List<String> warehouseIds(Account account) {
        return account.warehouseIds().stream().map(UUID::toString).toList();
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

    /** Keycloak answered with an error status. */
    private static class Refused extends IdentityProviderException {
        private final int status;

        Refused(int status, String reason) {
            super(UNAVAILABLE, reason);
            this.status = status;
        }
    }

    /** Keycloak answered {@code 409}. */
    private static final class Conflict extends Refused {
        Conflict(String reason) {
            super(409, reason);
        }
    }

    private static IdentityProviderException unavailable(String reason) {
        return new IdentityProviderException(IdentityProviderException.UNAVAILABLE, reason);
    }

    /** The reason names the step and the status or exception type only: response bodies and URLs stay out of it. */
    private static <T> T call(String step, Supplier<T> request) {
        T result;
        try {
            result = request.get();
        } catch (RestClientResponseException e) {
            String reason = "Keycloak answered " + e.getStatusCode().value() + " (" + step + ")";
            int status = e.getStatusCode().value();
            throw status == 409 ? new Conflict(reason) : new Refused(status, reason);
        } catch (RestClientException e) {
            Throwable cause = e.getMostSpecificCause();
            throw unavailable("Keycloak call failed: " + cause.getClass().getSimpleName() + " (" + step + ")");
        }
        if (result == null) {
            throw unavailable("Keycloak sent an empty answer (" + step + ")");
        }
        return result;
    }
}
