package com.wfp.seller.common.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.wfp.seller.support.IntegrationTestBase;
import com.wfp.seller.support.TestTokens;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

/**
 * The single role-less endpoint group: {@code POST /api/v1/seller-applications} and {@code GET .../me}. The
 * controllers come with the feature issue, so a request that passes authorization ends in "not found" here.
 */
class RoleLessAccessIntegrationTest extends IntegrationTestBase {

    private static final String APPLICATIONS = "/api/v1/seller-applications";
    private static final String ID = "0198c3a0-0000-7000-8000-0000000000e1";

    @Autowired
    MockMvc mvc;

    /** No roles claim, an empty one, and only the default roles Keycloak gives every self-registered user. */
    static Stream<Arguments> roleLessTokens() {
        return Stream.of(null, List.<String>of(),
                        List.of("default-roles-warehouse", "offline_access", "uma_authorization"))
                .map(roles -> Arguments.of("Bearer " + TestTokens.token(TestTokens.USER_ID.toString(), roles, null, null)));
    }

    static Stream<Arguments> roleLessEndpoints() {
        return Stream.of(Arguments.of("POST", APPLICATIONS), Arguments.of("GET", APPLICATIONS + "/me"));
    }

    static Stream<Arguments> otherEndpoints() {
        return Stream.of(
                Arguments.of("GET", APPLICATIONS),
                Arguments.of("PUT", APPLICATIONS),
                Arguments.of("GET", APPLICATIONS + "/"),
                Arguments.of("POST", APPLICATIONS + "/me"),
                Arguments.of("DELETE", APPLICATIONS + "/me"),
                Arguments.of("GET", APPLICATIONS + "/me/history"),
                Arguments.of("GET", APPLICATIONS + "/" + ID),
                Arguments.of("POST", APPLICATIONS + "/" + ID + "/approve"),
                Arguments.of("POST", APPLICATIONS + "/" + ID + "/reject"),
                Arguments.of("GET", "/api/v1/sellers"),
                Arguments.of("GET", "/api/v1/sellers/me"),
                Arguments.of("PUT", "/api/v1/sellers/me"),
                Arguments.of("GET", "/internal/v1/sellers"),
                Arguments.of("GET", "/test/whoami"),
                Arguments.of("GET", "/no/such/path"));
    }

    @ParameterizedTest
    @MethodSource("roleLessTokens")
    void authenticatedWithoutRole_passesTheRoleLessGroup(String token) throws Exception {
        for (var endpoint : roleLessEndpoints().map(Arguments::get).toList()) {
            int status = perform((String) endpoint[0], (String) endpoint[1], token).andReturn().getResponse().getStatus();
            // passed authorization: neither 401 nor 403, there is just no handler yet
            assertThat(status).as("%s %s", endpoint[0], endpoint[1]).isNotIn(401, 403).isLessThan(500);
        }
    }

    @ParameterizedTest
    @MethodSource("otherEndpoints")
    void authenticatedWithoutRole_gets403Elsewhere(String method, String path) throws Exception {
        for (var token : roleLessTokens().map(a -> (String) a.get()[0]).toList()) {
            perform(method, path, token)
                    .andExpect(status().isForbidden())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                    .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        }
    }

    @ParameterizedTest
    @MethodSource({"roleLessEndpoints", "otherEndpoints"})
    void anonymous_gets401(String method, String path) throws Exception {
        perform(method, path, null)
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    }

    @ParameterizedTest
    @ValueSource(strings = {Roles.SELLER, Roles.WAREHOUSE_WORKER, Roles.WAREHOUSE_MANAGER, Roles.ADMIN, Roles.SERVICE})
    void everyPlatformRole_passesTheDefaultRule(String role) throws Exception {
        perform("GET", "/test/whoami", TestTokens.bearer(role)).andExpect(status().isOk());
    }

    private org.springframework.test.web.servlet.ResultActions perform(String method, String path, String token)
            throws Exception {
        var builder = request(HttpMethod.valueOf(method), path).contentType(MediaType.APPLICATION_JSON).content("{}");
        return mvc.perform(token == null ? builder : builder.header(HttpHeaders.AUTHORIZATION, token));
    }
}
