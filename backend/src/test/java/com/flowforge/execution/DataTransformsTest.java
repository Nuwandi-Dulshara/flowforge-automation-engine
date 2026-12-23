package com.flowforge.execution;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class DataTransformsTest {
    private final ObjectMapper json = new ObjectMapper();
    private final DataTransforms transforms = new DataTransforms();

    @Test
    void parsesCsvWithQuotedDelimitersAndNewlines() {
        var csv = json.getNodeFactory().textNode("name,notes\r\n\"Doe, Jane\",\"First\nSecond\"\r\n");
        var rows = transforms.parseCsv(csv, ',');
        assertEquals("Doe, Jane", rows.get(0).path("name").asText());
        assertEquals("First\nSecond", rows.get(0).path("notes").asText());
        assertThrows(com.flowforge.common.ApiFailure.class,
                () -> transforms.parseCsv(json.getNodeFactory().textNode("a,a\r\nx,y"), ','));
        assertThrows(com.flowforge.common.ApiFailure.class,
                () -> transforms.parseCsv(json.getNodeFactory().textNode("a,b\r\nx,\"y"), ','));
    }

    @Test
    void aggregatesSortsAndProtectsSpreadsheetExport() throws Exception {
        var rows = json.readTree("""
                [{"name":"=SUM(A1)","n":10},{"name":"another","n":2},{"name":"another","n":2}]
                """);
        var distinct = transforms.distinct(rows, "");
        assertEquals(2, distinct.size());
        assertEquals(12, transforms.aggregate(distinct, "n", "SUM").asInt());
        assertEquals(2, transforms.sort(distinct, "n", "ASC").get(0).path("n").asInt());
        assertTrue(transforms.exportCsv(distinct, ',').asText().contains("'=SUM(A1)"));
    }

    @Test
    void previewsScalarAndValidationOperationsThroughTheRuntimeRegistry() throws Exception {
        var plan = new ExecutionPlan();
        var math = json.readTree("{\"operation\":\"ADD\",\"operand\":0.2}");
        assertEquals("0.3", plan.previewTransformation("MATHEMATICAL_TRANSFORMATION", math, json.readTree("0.1")).asText());
        var invalid = json.readTree("{\"targetType\":\"BOOLEAN\"}");
        assertThrows(com.flowforge.common.ApiFailure.class, () ->
                plan.previewTransformation("DATA_TYPE_CONVERSION", invalid, json.getNodeFactory().textNode("possibly")));
        var validation = json.readTree("""
                {"onFailure":"CONTINUE","rules":[{"field":"email","type":"EMAIL","required":true}]}
                """);
        var result = plan.previewTransformation("DATA_VALIDATION", validation, json.readTree("{\"email\":\"invalid\"}"));
        assertFalse(result.path("valid").asBoolean());
        assertEquals("email", result.path("errors").get(0).path("field").asText());
    }
}
