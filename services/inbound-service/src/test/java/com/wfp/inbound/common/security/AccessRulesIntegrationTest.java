package com.wfp.inbound.common.security;

import static org.junit.jupiter.params.provider.Arguments.arguments;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.wfp.inbound.support.IntegrationTestBase;
import com.wfp.inbound.support.TestTokens;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/**
 * The default rules of the filter chain (inbound-service.md): staff views ({@code /api/v1/ops/**}) are for warehouse
 * staff, seller views for the seller and ADMIN, and the technical role has no access anywhere. The controllers come
 * with the feature issues, so a request that passes authorization ends in "not found" here.
 */
class AccessRulesIntegrationTest extends IntegrationTestBase {

    private static final List<String> USER_ROLES =
            List.of(Roles.SELLER, Roles.WAREHOUSE_WORKER, Roles.WAREHOUSE_MANAGER, Roles.ADMIN);

    @Autowired
    MockMvc mvc;

    static Stream<Arguments> rules() {
        List<String> staff = List.of(Roles.WAREHOUSE_WORKER, Roles.WAREHOUSE_MANAGER, Roles.ADMIN);
        List<String> seller = List.of(Roles.SELLER, Roles.ADMIN);
        return Stream.of(
                arguments("/api/v1/ops/inbound-shipments", staff),
                arguments("/api/v1/ops/inbound-shipments/0198c3a0-0000-7000-8000-0000000000c1/receive", staff),
                arguments("/api/v1/inbound-shipments", seller),
                arguments("/api/v1/inbound-shipments/0198c3a0-0000-7000-8000-0000000000c1/submit", seller),
                arguments("/no/such/path", USER_ROLES),
                arguments("/internal/v1/anything", USER_ROLES));
    }

    static Stream<String> paths() {
        return rules().map(rule -> (String) rule.get()[0]);
    }

    /** The technical role and tokens without any platform role. */
    private static List<String> nonUserTokens() {
        return List.of(TestTokens.bearer(Roles.SERVICE), TestTokens.bearer(),
                TestTokens.bearer("default-roles-warehouse", "offline_access", "uma_authorization"),
                "Bearer " + TestTokens.token(TestTokens.USER_ID.toString(), null, null, null));
    }

    @ParameterizedTest
    @MethodSource("rules")
    void eachUserRole_passesOrGets403(String path, List<String> allowed) throws Exception {
        for (String role : USER_ROLES) {
            for (String method : List.of("GET", "POST")) {
                ResultActions result = perform(method, path, TestTokens.bearer(role));
                if (allowed.contains(role)) {
                    result.andExpect(status().isNotFound());
                } else {
                    expectForbidden(result);
                }
            }
        }
    }

    @ParameterizedTest
    @MethodSource("paths")
    void callersWithoutAUserRole_get403(String path) throws Exception {
        for (String token : nonUserTokens()) {
            expectForbidden(perform("GET", path, token));
            expectForbidden(perform("POST", path, token));
        }
    }

    @ParameterizedTest
    @MethodSource("paths")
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
