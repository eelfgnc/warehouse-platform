package com.wfp.activity.common.security;

import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.matchesPattern;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.wfp.activity.support.IntegrationTestBase;
import com.wfp.activity.support.TestTokens;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

class SecurityIntegrationTest extends IntegrationTestBase {

    @Autowired
    MockMvc mvc;

    @Test
    void noToken_returns401ProblemDetails() throws Exception {
        mvc.perform(get("/test/whoami"))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(header().string("WWW-Authenticate", "Bearer"))
                .andExpect(header().string("X-Correlation-Id", matchesPattern("[0-9a-f]{32}")))
                .andExpect(jsonPath("$.type").value("urn:wfp:problem:unauthenticated"))
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"))
                .andExpect(jsonPath("$.instance").value("/test/whoami"))
                .andExpect(jsonPath("$.correlationId").exists());
    }

    @Test
    void invalidToken_returns401ProblemDetails() throws Exception {
        mvc.perform(get("/test/whoami").header(HttpHeaders.AUTHORIZATION, "Bearer not-a-jwt"))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    }

    @Test
    void wrongRole_returns403ProblemDetails() throws Exception {
        mvc.perform(get("/test/manager-only").header(HttpHeaders.AUTHORIZATION, TestTokens.bearer(Roles.WAREHOUSE_WORKER)))
                .andExpect(status().isForbidden())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.type").value("urn:wfp:problem:access-denied"))
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"))
                .andExpect(jsonPath("$.correlationId").exists());
    }

    @Test
    void rightRole_isAllowed() throws Exception {
        mvc.perform(get("/test/manager-only").header(HttpHeaders.AUTHORIZATION, TestTokens.bearer(Roles.WAREHOUSE_MANAGER)))
                .andExpect(status().isOk());
    }

    @Test
    void currentUser_isReadFromTokenClaims() throws Exception {
        String staff = "Bearer " + TestTokens.token(TestTokens.USER_ID.toString(),
                List.of(Roles.WAREHOUSE_MANAGER), null, List.of("0198c3a0-0000-7000-8000-0000000000b1"));
        mvc.perform(get("/test/whoami").header(HttpHeaders.AUTHORIZATION, staff))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.userId").value(TestTokens.USER_ID.toString()))
                .andExpect(jsonPath("$.sellerId").doesNotExist())
                .andExpect(jsonPath("$.roles[0]").value("WAREHOUSE_MANAGER"))
                .andExpect(jsonPath("$.warehouseIds[0]").value("0198c3a0-0000-7000-8000-0000000000b1"));

        mvc.perform(get("/test/whoami").header(HttpHeaders.AUTHORIZATION, TestTokens.bearer(Roles.ADMIN)))
                .andExpect(jsonPath("$.sellerId").doesNotExist())
                .andExpect(jsonPath("$.warehouseIds").isEmpty());
    }

    @Test
    void tokenWithMalformedIdentifier_returns401() throws Exception {
        String token = TestTokens.token("not-a-uuid", List.of(Roles.WAREHOUSE_WORKER), null, null);
        mvc.perform(get("/test/whoami").header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    }

    @Test
    void sellerTokenWithoutSellerId_returns401() throws Exception {
        String token = TestTokens.token(TestTokens.USER_ID.toString(), List.of(Roles.SELLER), null, null);
        mvc.perform(get("/test/whoami").header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    }

    @Test
    void serviceToken_hasNoAccess() throws Exception {
        // activity-service has no endpoint for other services (activity-service.md)
        mvc.perform(get("/test/whoami").header(HttpHeaders.AUTHORIZATION, TestTokens.bearer(Roles.SERVICE)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
    }

    @Test
    void health_isPublic_andProbesAreExposed() throws Exception {
        mvc.perform(get("/actuator/health/liveness")).andExpect(status().isOk());
        mvc.perform(get("/actuator/health/readiness")).andExpect(status().isOk());
        mvc.perform(get("/actuator/prometheus")).andExpect(status().isOk());
        mvc.perform(get("/actuator/env")).andExpect(status().isUnauthorized());
    }

    @Test
    void correlationId_isTheTraceIdOfTheIncomingTraceparent() throws Exception {
        String traceId = "4bf92f3577b34da6a3ce929d0e0e4736";
        mvc.perform(get("/test/conflict")
                        .header("traceparent", "00-" + traceId + "-00f067aa0ba902b7-01")
                        .header(HttpHeaders.AUTHORIZATION, TestTokens.bearer(Roles.WAREHOUSE_MANAGER)))
                .andExpect(header().string("X-Correlation-Id", traceId))
                .andExpect(jsonPath("$.correlationId").value(traceId));
    }

    @Test
    void errorsNeverLeakInternals() throws Exception {
        mvc.perform(get("/test/boom").header(HttpHeaders.AUTHORIZATION, TestTokens.bearer(Roles.WAREHOUSE_MANAGER)))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.code").value("INTERNAL_ERROR"))
                .andExpect(content().string(not(containsString("secret_table"))));
    }

    @Test
    void postWithoutToken_isRejectedBeforeValidation() throws Exception {
        mvc.perform(post("/test/validate").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errors").doesNotExist());
        // sanity: roles list contains what the token says
        mvc.perform(get("/test/whoami").header(HttpHeaders.AUTHORIZATION, TestTokens.bearer(Roles.ADMIN, Roles.WAREHOUSE_MANAGER)))
                .andExpect(jsonPath("$.roles", hasItem("ADMIN")));
    }
}
 