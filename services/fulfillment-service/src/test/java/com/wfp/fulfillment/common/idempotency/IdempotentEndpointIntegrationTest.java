package com.wfp.fulfillment.common.idempotency;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.wfp.fulfillment.common.security.Roles;
import com.wfp.fulfillment.support.IntegrationTestBase;
import com.wfp.fulfillment.support.TestTokens;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** End-to-end flow of {@code IdempotencyService.execute} through a controller. */
class IdempotentEndpointIntegrationTest extends IntegrationTestBase {

    @Autowired MockMvc mvc;
    @Autowired org.springframework.jdbc.core.simple.JdbcClient jdbc;

    private MockHttpServletRequestBuilder request(String key, String mode, String body) {
        var builder = post("/test/idempotent").param("mode", mode).contentType(MediaType.APPLICATION_JSON).content(body)
                .header(HttpHeaders.AUTHORIZATION, TestTokens.bearer(Roles.SELLER));
        return key == null ? builder : builder.header("Idempotency-Key", key);
    }

    @Test
    void sameKeyAndBody_replaysTheStoredResponseWithoutExecutingAgain() throws Exception {
        String key = UUID.randomUUID().toString();
        String location = mvc.perform(request(key, "ok", "{\"a\":1}")).andExpect(status().isCreated())
                .andReturn().getResponse().getHeader("Location");

        mvc.perform(request(key, "ok", "{ \"a\": 1 }"))
                .andExpect(status().isCreated())
                .andExpect(header().string("Location", location))
                .andExpect(jsonPath("$.execution").value(Integer.parseInt(location.substring(location.lastIndexOf('/') + 1))));
    }

    @Test
    void sameKeyDifferentBody_returns422() throws Exception {
        String key = UUID.randomUUID().toString();
        mvc.perform(request(key, "ok", "{\"a\":1}")).andExpect(status().isCreated());

        mvc.perform(request(key, "ok", "{\"a\":2}"))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REUSED"));
    }

    @Test
    void failedRequestReleasesTheKey_soARetryRunsAgain() throws Exception {
        String key = UUID.randomUUID().toString();
        mvc.perform(request(key, "fail", "{}")).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("BUSINESS_RULE"));

        mvc.perform(request(key, "ok", "{}")).andExpect(status().isCreated()); // the key was released, the retry runs
    }

    @Test
    void invalidKey_returns400NotInternalError() throws Exception {
        mvc.perform(request("x".repeat(65), "ok", "{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors[0].field").value("Idempotency-Key"))
                .andExpect(jsonPath("$.errors[0].code").value("SIZE"));
        mvc.perform(request("not-a-uuid", "ok", "{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].code").value("INVALID_FORMAT"));
    }

    @Test
    void withoutKey_theOperationJustRuns() throws Exception {
        mvc.perform(request(null, "ok", "{}")).andExpect(status().isCreated());
        mvc.perform(request(null, "ok", "{}")).andExpect(status().isCreated());
    }

    @Test
    void returnedErrorResponse_rollsBackTheBusinessWrites_andReleasesTheKey() throws Exception {
        String key = UUID.randomUUID().toString();
        String body = "{\"rollback\":\"" + key + "\"}";
        mvc.perform(request(key, "return-error", body)).andExpect(status().isUnprocessableContent());

        org.assertj.core.api.Assertions.assertThat(jdbc.sql("SELECT count(*) FROM processed_event WHERE topic = 'rollback.test' AND event_id = ?")
                .param(UUID.nameUUIDFromBytes(body.getBytes())).query(Long.class).single()).isZero();
        mvc.perform(request(key, "return-error", body)).andExpect(status().isUnprocessableContent()); // key was released
    }

    @Test
    void secretsCanBeLeftOutOfTheStoredResponse() throws Exception {
        String key = UUID.randomUUID().toString();
        var secret = post("/test/idempotent-secret").contentType(MediaType.APPLICATION_JSON).content("{}")
                .header(HttpHeaders.AUTHORIZATION, TestTokens.bearer(Roles.SELLER)).header("Idempotency-Key", key);

        mvc.perform(secret).andExpect(status().isCreated()).andExpect(jsonPath("$.temporaryPassword").value("s3cret"));

        mvc.perform(secret).andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value("u-1"))
                .andExpect(jsonPath("$.temporaryPassword").doesNotExist());
        org.assertj.core.api.Assertions.assertThat(jdbc.sql("SELECT response_body::text FROM idempotency_record WHERE idempotency_key = ?")
                .param(key).query(String.class).single()).doesNotContain("s3cret");
    }
}
