package com.wfp.activity.common.security;

import static org.junit.jupiter.params.provider.Arguments.arguments;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.wfp.activity.support.IntegrationTestBase;
import com.wfp.activity.support.TestTokens;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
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
 * The default rules of the filter chain (activity-service.md, REST API): the staff audit view is for managers and
 * admins, the seller audit view for sellers, notifications for every user role, and the technical role has no
 * access anywhere. Only paths without an endpoint are used, so an authorized request ends in "not found".
 */
class AccessRulesIntegrationTest extends IntegrationTestBase {

    private static final List<String> USER_ROLES =
            List.of(Roles.SELLER, Roles.WAREHOUSE_WORKER, Roles.WAREHOUSE_MANAGER, Roles.ADMIN);

    @Autowired
    MockMvc mvc;

    static Stream<Arguments> rules() {
        List<String> auditStaff = List.of(Roles.WAREHOUSE_MANAGER, Roles.ADMIN);
        List<String> seller = List.of(Roles.SELLER);
        return Stream.of(
                // the audit endpoints exist (see their integration tests); here only the rules of the two prefixes
                arguments("/api/v1/ops/no-such-resource", auditStaff),
                arguments("/api/v1/ops/audit-entries/0198c3a0-0000-7000-8000-0000000000c1/none", auditStaff),
                arguments("/api/v1/audit-entries/no-such/resource", seller),
                arguments("/no/such/path", USER_ROLES),
                arguments("/internal/v1/anything", List.of()));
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

    /** Unlike the other rules, the notification prefix also lets users without a role in (TL-10). */
    @Test
    void notifications_areOpenToEveryUser_alsoWithoutARole_butNotToServices() throws Exception {
        String path = "/api/v1/notifications/no-such/resource";
        List<String> users = new java.util.ArrayList<>(USER_ROLES.stream().map(TestTokens::bearer).toList());
        users.addAll(nonUserTokens().subList(1, nonUserTokens().size()));
        for (String method : List.of("GET", "POST")) {
            for (String token : users) {
                perform(method, path, token).andExpect(status().isNotFound());
            }
            expectForbidden(perform(method, path, TestTokens.bearer(Roles.SERVICE)));
            perform(method, path, null).andExpect(status().isUnauthorized());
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
