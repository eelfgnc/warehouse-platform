package com.wfp.warehouse.common.error;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.wfp.warehouse.common.security.Roles;
import com.wfp.warehouse.support.IntegrationTestBase;
import com.wfp.warehouse.support.TestTokens;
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

    private static MockHttpServletRequestBuilder asManager(MockHttpServletRequestBuilder request) {
        return request.header(HttpHeaders.AUTHORIZATION, TestTokens.bearer(Roles.WAREHOUSE_MANAGER));
    }

    @Test
    void bodyValidation_returns422WithFieldErrors() throws Exception {
        mvc.perform(asManager(post("/test/validate")).contentType(MediaType.APPLICATION_JSON)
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
        mvc.perform(asManager(post("/test/validate")).contentType(MediaType.APPLICATION_JSON).content("{not json"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MALFORMED_REQUEST"))
                .andExpect(jsonPath("$.type").value("urn:wfp:problem:malformed-request"));
    }

    @Test
    void unknownResource_returns404() throws Exception {
        mvc.perform(asManager(get("/api/v1/nothing")))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"))
                .andExpect(jsonPath("$.instance").value("/api/v1/nothing"));
    }

    @Test
    void wrongMethod_returns405() throws Exception {
        mvc.perform(asManager(post("/test/whoami")))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(jsonPath("$.code").value("MALFORMED_REQUEST"));
    }

    @Test
    void apiException_usesItsStatusAndCode() throws Exception {
        mvc.perform(asManager(get("/test/conflict")))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.type").value("urn:wfp:problem:duplicate-warehouse-code"))
                .andExpect(jsonPath("$.title").value("Duplicate warehouse code"))
                .andExpect(jsonPath("$.detail").value("Warehouse code IST-1 already exists."))
                .andExpect(jsonPath("$.code").value("DUPLICATE_WAREHOUSE_CODE"));
    }

    @Test
    void optimisticLockFailure_returns409ConcurrentModification() throws Exception {
        mvc.perform(asManager(get("/test/stale")))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CONCURRENT_MODIFICATION"));
    }

    @Test
    void nullMembersAreOmitted() throws Exception {
        mvc.perform(asManager(get("/test/conflict")))
                .andExpect(jsonPath("$.errors").doesNotExist());
    }

    // --- TL-1: parameters and headers are 400 VALIDATION_FAILED, body rules are 422 with JSON paths ---

    @Test
    void invalidPathParameter_returns400ValidationFailed() throws Exception {
        mvc.perform(asManager(get("/test/id/not-a-uuid")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors[0].field").value("id"))
                .andExpect(jsonPath("$.errors[0].code").value("INVALID_FORMAT"));
    }

    @Test
    void invalidQueryParameterType_returns400ValidationFailed() throws Exception {
        mvc.perform(asManager(get("/test/list?size=abc")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors[0].field").value("size"));
    }

    @Test
    void queryParameterConstraint_returns400WithParameterName() throws Exception {
        mvc.perform(asManager(get("/test/list?size=101")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors[0].field").value("size"))
                .andExpect(jsonPath("$.errors[0].code").value("MAX"));
    }

    @Test
    void missingQueryParameter_returns400() throws Exception {
        mvc.perform(asManager(get("/test/required-param")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors[0].field").value("q"))
                .andExpect(jsonPath("$.errors[0].code").value("REQUIRED"));
    }

    @Test
    void missingRequiredHeader_returns400WithHeaderName() throws Exception {
        mvc.perform(asManager(get("/test/required-header")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors[0].field").value("X-Required"))
                .andExpect(jsonPath("$.errors[0].code").value("REQUIRED"));
    }

    @Test
    void bodyErrorsWithConstrainedHeader_stay422WithJsonPaths() throws Exception {
        mvc.perform(asManager(post("/test/combined")).header("Idempotency-Key", "short")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"lines\":[{\"quantity\":2},{\"quantity\":0}]}"))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors[0].field").value("lines[1].quantity"))
                .andExpect(jsonPath("$.errors[0].code").value("MIN"));
    }

    @Test
    void headerErrorWithValidBody_returns400() throws Exception {
        mvc.perform(asManager(post("/test/combined")).header("Idempotency-Key", "far-too-long-key")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"lines\":[{\"quantity\":2}]}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("Idempotency-Key"))
                .andExpect(jsonPath("$.errors[0].code").value("SIZE"));
    }

    @Test
    void malformedBodyWithConstrainedHeader_isStillMalformedRequest() throws Exception {
        mvc.perform(asManager(post("/test/combined")).header("Idempotency-Key", "ok")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"lines\":\"x\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MALFORMED_REQUEST"));
    }

    @Test
    void tooLargeUpload_returns413FileTooLarge() throws Exception {
        mvc.perform(asManager(get("/test/too-large")))
                .andExpect(status().isContentTooLarge())
                .andExpect(jsonPath("$.code").value("FILE_TOO_LARGE"))
                .andExpect(jsonPath("$.type").value("urn:wfp:problem:file-too-large"));
    }

    @Test
    void unsupportedMediaType_returns415() throws Exception {
        mvc.perform(asManager(post("/test/validate")).contentType(MediaType.TEXT_PLAIN).content("x"))
                .andExpect(status().isUnsupportedMediaType())
                .andExpect(jsonPath("$.code").value("UNSUPPORTED_MEDIA_TYPE"));
    }

    private org.springframework.test.web.servlet.ResultActions enumBody(String json) throws Exception {
        return mvc.perform(asManager(post("/test/enum")).contentType(MediaType.APPLICATION_JSON).content(json));
    }

    @Test
    void unknownEnumString_returns422WithBeanValidationStylePath() throws Exception {
        for (String value : new String[] {"\"BOX\"", "\"a\"", "\"\"", "\"1\""}) {
            enumBody("{\"items\":[{\"mode\":\"A\"},{\"mode\":" + value + "}]}")
                    .andExpect(status().isUnprocessableContent())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                    .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                    .andExpect(jsonPath("$.errors[0].field").value("items[1].mode"))
                    .andExpect(jsonPath("$.errors[0].message").value("must be one of A, B"));
        }
        enumBody("{\"items\":[{\"modes\":[\"A\",\"X\"]}]}")
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.errors[0].field").value("items[0].modes[1]"));
        enumBody("{\"items\":[{\"mode\":\"B\"}]}").andExpect(status().isOk());
    }

    @Test
    void nonStringEnumValuesAndWrongTypes_stayMalformed400_numbersAreNeverOrdinals() throws Exception {
        for (String bad : new String[] {
                "{\"items\":[{\"mode\":1}]}", "{\"items\":[{\"mode\":0}]}", "{\"items\":[{\"mode\":true}]}",
                "{\"items\":[{\"mode\":{}}]}", "{\"items\":[{\"mode\":[]}]}",
                "{\"items\":[{\"count\":1.9}]}", "{\"items\":[{\"count\":\"5\"}]}",
                "{\"items\":[{\"text\":12345}]}", "{\"items\":[{\"text\":true}]}", "{\"items\":[{\"text\":1.5}]}"}) {
            enumBody(bad).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("MALFORMED_REQUEST"));
        }
        enumBody("{\"items\":[{\"count\":5,\"text\":\"x\"}]}").andExpect(status().isOk());
    }

    @Test
    void booleanParametersAreStrict_primitiveAndWrapper() throws Exception {
        for (String bad : new String[] {"yes", "1", "on", "TRUE", "%20true", "maybe"}) {
            mvc.perform(asManager(get(java.net.URI.create("/test/flag?flag=" + bad)))).andExpect(status().isBadRequest());
            mvc.perform(asManager(get(java.net.URI.create("/test/flag?flag=true&wrapper=" + bad)))).andExpect(status().isBadRequest());
        }
        mvc.perform(asManager(get("/test/flag?flag=true&wrapper=false"))).andExpect(status().isOk());
    }
}
