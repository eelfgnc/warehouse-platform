package com.wfp.warehouse.common.openapi;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import com.wfp.warehouse.support.IntegrationTestBase;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * ADR-0013 contract check: the generated OpenAPI document must equal the committed {@code openapi.json},
 * so every API change shows up as a diff in the PR. After an intended change regenerate the file with
 * {@code ./mvnw test -Dtest=OpenApiDriftTest -Dopenapi.update=true}.
 */
class OpenApiDriftTest extends IntegrationTestBase {

    private static final Path COMMITTED = Path.of("openapi.json");

    @Autowired MockMvc mvc;
    @Autowired JsonMapper json;

    @Test
    void generatedDocumentMatchesCommittedOpenApiJson() throws Exception {
        String generated = mvc.perform(get("/v3/api-docs")).andReturn().getResponse().getContentAsString();
        JsonNode generatedTree = json.readTree(generated);

        if (Boolean.getBoolean("openapi.update")) {
            String pretty = json.writer().with(SerializationFeature.INDENT_OUTPUT).writeValueAsString(generatedTree);
            Files.writeString(COMMITTED, pretty + "\n", StandardCharsets.UTF_8);
        }

        assertThat(COMMITTED).as("committed openapi.json").exists();
        JsonNode committed = json.readTree(Files.readString(COMMITTED, StandardCharsets.UTF_8));
        assertThat(generatedTree).as("OpenAPI drift: regenerate with -Dopenapi.update=true").isEqualTo(committed);
    }

    @Test
    void testOnlyEndpointsAreNotPartOfTheContract() throws Exception {
        String generated = mvc.perform(get("/v3/api-docs")).andReturn().getResponse().getContentAsString();
        assertThat(json.readTree(generated).path("paths").propertyNames()).allMatch(path -> path.startsWith("/api/v1/")
                || path.startsWith("/internal/v1/"));
    }
}
