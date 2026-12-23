package com.flowforge.execution;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.flowforge.common.ApiFailure;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ExecutionExpressionsTest {
    private final ObjectMapper json = new ObjectMapper();
    private final ExecutionExpressions expressions = new ExecutionExpressions();

    @Test
    void resolvesTypedArrayValuesAndInterpolatesNodeOutputs() throws Exception {
        var input = json.readTree("{\"items\":[{\"quantity\":4}]}");
        var routes = json.readTree("{\"verify\":{\"value\":{\"ok\":true}}}");
        var variables = JsonNodeFactory.instance.objectNode();
        assertEquals(4, expressions.resolve("{{input.items[0].quantity}}", input, variables, routes).intValue());
        assertEquals("verified=true", expressions.resolve("verified={{nodes.verify.output.ok}}",
                input, variables, routes).textValue());
        assertThrows(ApiFailure.class, () -> expressions.resolve("{{environment.PATH}}", input, variables, routes));
        assertThrows(ApiFailure.class, () -> expressions.resolve("{{input.items[1].quantity}}", input, variables, routes));
    }

    @Test
    void evaluatesNestedConditionsAndNullWithoutCoercingNullToText() throws Exception {
        var rule = json.readTree("""
                {"combinator":"AND","conditions":[
                  {"leftOperand":"{{input.amount}}","operator":"GREATER_THAN","rightOperand":5},
                  {"combinator":"NOT","conditions":[
                    {"leftOperand":"{{input.optional}}","operator":"IS_NOT_NULL"}
                  ]}
                ]}
                """);
        var input = json.readTree("{\"amount\":8,\"optional\":null}");
        var context = JsonNodeFactory.instance.objectNode();
        assertTrue(expressions.condition(rule, input, context, context, 0));
    }
}
