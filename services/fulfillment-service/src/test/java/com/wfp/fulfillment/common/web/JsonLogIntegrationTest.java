package com.wfp.fulfillment.common.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import com.wfp.fulfillment.common.inbox.IdempotentConsumer;
import com.wfp.fulfillment.common.security.Roles;
import com.wfp.fulfillment.support.CloudEvents;
import com.wfp.fulfillment.support.IntegrationTestBase;
import com.wfp.fulfillment.support.TestTokens;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpHeaders;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Every JSON log line written in a request or an event handler has {@code traceId} and {@code spanId} (ADR-0012). */
@ExtendWith(OutputCaptureExtension.class)
class JsonLogIntegrationTest extends IntegrationTestBase {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Autowired
    MockMvc mvc;

    @Autowired
    IdempotentConsumer inbox;

    @Test
    void lineWrittenInARequest_hasTheCorrelationIdAsTraceIdAndASpanId(CapturedOutput output) throws Exception {
        String correlationId = mvc.perform(get("/test/boom")
                        .header(HttpHeaders.AUTHORIZATION, TestTokens.bearer(Roles.SELLER)))
                .andReturn().getResponse().getHeader("X-Correlation-Id");

        JsonNode line = lineContaining(output, correlationId);
        assertThat(line.path("traceId").asString()).isEqualTo(correlationId);
        assertThat(line.path("spanId").asString()).matches("[0-9a-f]{16}");
        assertThat(MDC.get("spanId")).isNull(); // removed after the request
    }

    @Test
    void lineWrittenInAnEventHandler_hasTheTraceIdAndSpanIdOfTheEvent(CapturedOutput output) {
        String traceId = "4bf92f3577b34da6a3ce929d0e0e4736";
        String spanId = "00f067aa0ba902b7";
        String marker = "handler-" + UUID.randomUUID();
        String json = CloudEvents.inboundShipmentSubmitted(UUID.randomUUID()).replace("\"unknownFutureAttribute\"",
                "\"traceparent\":\"00-" + traceId + "-" + spanId + "-01\",\"unknownFutureAttribute\"");

        inbox.handle("topic", json, event -> LoggerFactory.getLogger(getClass()).info(marker));

        JsonNode line = lineContaining(output, marker);
        assertThat(line.path("traceId").asString()).isEqualTo(traceId);
        assertThat(line.path("spanId").asString()).isEqualTo(spanId);
        assertThat(MDC.get("spanId")).isNull(); // restored after the handler
    }

    private static JsonNode lineContaining(CapturedOutput output, String text) {
        String line = output.getOut().lines().filter(l -> l.startsWith("{") && l.contains(text)).findFirst()
                .orElseThrow(() -> new AssertionError("No JSON log line contains " + text));
        return JSON.readTree(line);
    }
}
