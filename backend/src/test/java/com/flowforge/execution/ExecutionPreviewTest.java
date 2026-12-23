package com.flowforge.execution;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ExecutionPreviewTest {
    @Test
    void redactsNestedAndConfiguredFieldsAndBoundsThePreview() throws Exception {
        var json = new ObjectMapper();
        var renderer = new ExecutionPreview("internal credential");
        var preview = renderer.render(json.readTree("""
                {"request":[{"api-key":"sample-api-value","internalCredential":"sample-internal-value",
                  "mode":"test"}],"extra":"Bearer example-opaque"}
                """));
        var request = preview.value().path("request").get(0);
        assertEquals("[Redacted]", request.path("api-key").asText());
        assertEquals("[Redacted]", request.path("internalCredential").asText());
        assertEquals("test", request.path("mode").asText());
        assertEquals("[Redacted]", preview.value().path("extra").asText());
        assertTrue(renderer.render(json.createObjectNode().put("content", "A".repeat(10_000))).truncated());
    }
}
