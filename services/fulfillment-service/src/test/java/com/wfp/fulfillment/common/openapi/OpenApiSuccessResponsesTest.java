package com.wfp.fulfillment.common.openapi;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Every operation of the committed {@code openapi.json} must say what it answers on success, because the
 * frontend types are generated from that file. springdoc drops the default response of an operation that
 * declares others, so declare it with {@code @ApiResponse(responseCode = "200", useReturnTypeSchema = true)}.
 */
class OpenApiSuccessResponsesTest {

    private static final Set<String> METHODS = Set.of("get", "put", "post", "delete", "patch", "head", "options", "trace");

    @Test
    void everyOperationDeclaresASuccessResponseWithASchema() throws Exception {
        JsonNode paths = JsonMapper.builder().build()
                .readTree(Files.readString(Path.of("openapi.json"), StandardCharsets.UTF_8))
                .path("paths");
        List<String> withoutSuccess = new ArrayList<>();
        List<String> withoutSchema = new ArrayList<>();
        int operations = 0;
        for (var path : paths.properties()) {
            for (var method : path.getValue().properties()) {
                if (!METHODS.contains(method.getKey())) {
                    continue;
                }
                operations++;
                String name = method.getKey().toUpperCase() + " " + path.getKey();
                boolean success = false;
                for (var response : method.getValue().path("responses").properties()) {
                    String status = response.getKey();
                    if (!status.startsWith("2")) {
                        continue;
                    }
                    success = true;
                    JsonNode content = response.getValue().path("content");
                    // 204 has no body by definition
                    if (!status.equals("204") && (content.isEmpty()
                            || content.values().stream().anyMatch(type -> type.path("schema").isEmpty()))) {
                        withoutSchema.add(name + " " + status);
                    }
                }
                if (!success) {
                    withoutSuccess.add(name);
                }
            }
        }

        assertThat(operations).as("operations in openapi.json").isPositive();
        assertThat(withoutSuccess).as("operations without a 2xx response").isEmpty();
        assertThat(withoutSchema).as("2xx responses without a content schema").isEmpty();
    }
}
