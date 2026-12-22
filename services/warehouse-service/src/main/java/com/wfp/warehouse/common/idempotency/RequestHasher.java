package com.wfp.warehouse.common.idempotency;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Map;
import java.util.TreeMap;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** SHA-256 over operation + path + canonical body (ADR-0018 6.3). Key order and whitespace do not matter. */
@Component
public class RequestHasher {

    private final JsonMapper json;

    public RequestHasher(JsonMapper json) {
        this.json = json;
    }

    public String hash(String operation, String path, String body) {
        String canonicalBody = body == null || body.isBlank() ? "" : canonical(json.readTree(body));
        String input = operation + "\n" + path + "\n" + canonicalBody;
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(input.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String canonical(JsonNode node) {
        StringBuilder out = new StringBuilder();
        append(node, out);
        return out.toString();
    }

    private static void append(JsonNode node, StringBuilder out) {
        if (node.isObject()) {
            Map<String, JsonNode> sorted = new TreeMap<>();
            node.properties().forEach(e -> sorted.put(e.getKey(), e.getValue()));
            out.append('{');
            sorted.forEach((name, value) -> {
                out.append('"').append(name).append("\":");
                append(value, out);
                out.append(',');
            });
            out.append('}');
        } else if (node.isArray()) {
            out.append('[');
            for (int i = 0; i < node.size(); i++) {
                append(node.get(i), out);
                out.append(',');
            }
            out.append(']');
        } else {
            out.append(node);
        }
    }
}
