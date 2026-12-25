package com.wfp.warehouse.common.security;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.wfp.warehouse.support.IntegrationTestBase;
import com.wfp.warehouse.support.TestTokens;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/**
 * The default rules of the filter chain: {@code /internal/**} is for the technical role only, everything else for
 * warehouse staff (warehouse-service.md: sellers have no access). The controllers come with the feature issues, so a
 * request that passes authorization ends in "not found" here.
 */
class StaffOnlyAccessIntegrationTest extends IntegrationTestBase {

    @Autowired
    MockMvc mvc;

    static Stream<String> publicApiPaths() {
        return Stream.of("/api/v1/warehouses", "/api/v1/locations", "/api/v1/staff-members", "/api/v1/tasks",
                "/api/v1/staff-members/me", "/no/such/path");
    }

    static Stream<String> internalPaths() {
        return Stream.of("/internal/v1/warehouses", "/internal/v1/locations", "/internal/v1/anything-else");
    }

    static Stream<String> allPaths() {
        return Stream.concat(publicApiPaths(), internalPaths());
    }

    /** A seller, the technical role, and tokens without any platform role. */
    private static List<String> nonStaffTokens() {
        return List.of(TestTokens.bearer(Roles.SELLER), TestTokens.bearer(Roles.SERVICE), TestTokens.bearer(),
                TestTokens.bearer("default-roles-warehouse", "offline_access", "uma_authorization"),
                "Bearer " + TestTokens.token(TestTokens.USER_ID.toString(), null, null, null));
    }

    @ParameterizedTest
    @MethodSource("publicApiPaths")
    void staff_passTheDefaultRule(String path) throws Exception {
        for (String role : List.of(Roles.WAREHOUSE_WORKER, Roles.WAREHOUSE_MANAGER, Roles.ADMIN)) {
            // these lists exist (issues #56, #59, #72, #128); the other paths have no handler yet or, for /me, the caller
            // has no staff record. Workers may not list staff.
            int expected = List.of("/api/v1/warehouses", "/api/v1/locations", "/api/v1/tasks").contains(path) ? 200 : 404;
            if (path.equals("/api/v1/staff-members")) {
                expected = role.equals(Roles.WAREHOUSE_WORKER) ? 403 : 200;
            }
            perform("GET", path, TestTokens.bearer(role)).andExpect(status().is(expected));
        }
    }

    @ParameterizedTest
    @MethodSource("publicApiPaths")
    void everybodyElse_gets403(String path) throws Exception {
        for (String token : nonStaffTokens()) {
            expectForbidden(perform("GET", path, token));
            expectForbidden(perform("POST", path, token));
        }
    }

    @ParameterizedTest
    @MethodSource("internalPaths")
    void internalPaths_letTheTechnicalRoleIn(String path) throws Exception {
        // the snapshot lists exist (issue #69); a path without a handler is 404 after the authorization passed
        perform("GET", path, TestTokens.bearer(Roles.SERVICE)).andExpect(status()
                .is(List.of("/internal/v1/warehouses", "/internal/v1/locations").contains(path) ? 200 : 404));
    }

    @ParameterizedTest
    @MethodSource("internalPaths")
    void internalPaths_refuseUserTokens(String path) throws Exception {
        for (String role : List.of(Roles.SELLER, Roles.WAREHOUSE_WORKER, Roles.WAREHOUSE_MANAGER, Roles.ADMIN)) {
            expectForbidden(perform("GET", path, TestTokens.bearer(role)));
        }
    }

    @ParameterizedTest
    @MethodSource("allPaths")
    void anonymous_gets401(String path) throws Exception {
        perform("GET", path, null)
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    }

    private static void expectForbidden(ResultActions result) throws Exception {
        result.andExpect(status().isForbidden())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
    }

    private ResultActions perform(String method, String path, String token) throws Exception {
        var builder = request(HttpMethod.valueOf(method), path).contentType(MediaType.APPLICATION_JSON).content("{}");
        return mvc.perform(token == null ? builder : builder.header(HttpHeaders.AUTHORIZATION, token));
    }
}
