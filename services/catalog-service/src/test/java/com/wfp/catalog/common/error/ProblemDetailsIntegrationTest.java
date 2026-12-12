package com.wfp.catalog.common.error;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.wfp.catalog.common.security.Roles;
import com.wfp.catalog.support.IntegrationTestBase;
import com.wfp.catalog.support.TestTokens;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** api-conventions section 5: every error is {@code application/problem+json} with stable type, code and correlationId. */
class ProblemDetailsIntegrationTest extends IntegrationTestBase {

    @Autowired
    MockMvc mvc;

    private static MockHttpServletRequestBuilder asSeller(MockHttpServletRequestBuilder request) {
        return request.header(HttpHeaders.AUTHORIZATION, TestTokens.bearer(Roles.SELLER));
    }

    @Test
    void bodyValidation_returns422WithFieldErrors() throws Exception {
        mvc.perform(asSeller(post("/test/validate")).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"too long name\"}"))
                .andExpect(status().isUnprocessableContent())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.type").value("urn:wfp:problem:validation-failed"))
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors[0].field").value("name"))
                .andExpect(jsonPath("$.errors[0].code").value("SIZE"))
                .andExpect(jsonPath("$.errors[0].message").exists())
                .andExpect(jsonPath("$.correlationId").exists());
    }

    @Test
    void malformedJson_returns400() throws Exception {
        mvc.perform(asSeller(post("/test/validate")).contentType(MediaType.APPLICATION_JSON).content("{not json"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MALFORMED_REQUEST"))
                .andExpect(jsonPath("$.type").value("urn:wfp:problem:malformed-request"));
    }

    @Test
    void wrongParameterType_returns400() throws Exception {
        mvc.perform(asSeller(get("/test/number/abc")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MALFORMED_REQUEST"));
    }

    @Test
    void unknownResource_returns404() throws Exception {
        mvc.perform(asSeller(get("/api/v1/nothing")))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"))
                .andExpect(jsonPath("$.instance").value("/api/v1/nothing"));
    }

    @Test
    void wrongMethod_returns405() throws Exception {
        mvc.perform(asSeller(post("/test/whoami")))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(jsonPath("$.code").value("METHOD_NOT_ALLOWED"));
    }

    @Test
    void apiException_usesItsStatusAndCode() throws Exception {
        mvc.perform(asSeller(get("/test/conflict")))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.type").value("urn:wfp:problem:duplicate-sku"))
                .andExpect(jsonPath("$.title").value("Duplicate sku"))
                .andExpect(jsonPath("$.detail").value("SKU ABC-1 already exists."))
                .andExpect(jsonPath("$.code").value("DUPLICATE_SKU"));
    }

    @Test
    void optimisticLockFailure_returns409ConcurrentModification() throws Exception {
        mvc.perform(asSeller(get("/test/stale")))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CONCURRENT_MODIFICATION"));
    }

    @Test
    void nullMembersAreOmitted() throws Exception {
        mvc.perform(asSeller(get("/test/conflict")))
                .andExpect(jsonPath("$.errors").doesNotExist());
    }
}
