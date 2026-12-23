package com.flowforge.execution;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ExecutionPlanTest {
    @Test
    void routesInputToTheSelectedBranchAndRecordsSkippedNodes() throws Exception {
        var json = new ObjectMapper();
        var graph = json.readTree("""
                {"nodes":[
                  {"id":"start","type":"MANUAL_TRIGGER","config":{}},
                  {"id":"test","type":"IF_ELSE","config":{
                    "leftOperand":"{{input.amount}}","operator":"GREATER_THAN","rightOperand":"10"}},
                  {"id":"yes","type":"LOG_MESSAGE","config":{"message":"High"}},
                  {"id":"no","type":"LOG_MESSAGE","config":{"message":"Low"}}
                ],"edges":[
                  {"source":"start","target":"test","sourceHandle":"output"},
                  {"source":"test","target":"yes","sourceHandle":"true"},
                  {"source":"test","target":"no","sourceHandle":"false"}
                ]}
                """);
        var input = json.readTree("{\"amount\":14}");
        var plan = new ExecutionPlan();
        var steps = new ArrayList<ExecutionPlan.Step>();
        plan.validate(graph);

        var output = plan.run(graph, input, steps::add);

        assertEquals(json.readTree("{\"yes\":{\"amount\":14}}"), output);
        assertEquals("High", steps.get(2).message());
        assertEquals("SKIPPED", steps.get(3).status());
    }

    @Test
    void firstMergeContinuesBeforeTheOtherPathSettlesAndRunsOnce() throws Exception {
        var json = new ObjectMapper();
        var graph = json.readTree("""
                {"nodes":[
                  {"id":"start","type":"MANUAL_TRIGGER","config":{}},
                  {"id":"left","type":"SET_VARIABLE","config":{"variableName":"a","value":"one"}},
                  {"id":"right","type":"SET_VARIABLE","config":{"variableName":"b","value":"two"}},
                  {"id":"merge","type":"MERGE","config":{"strategy":"FIRST"}}
                ],"edges":[
                  {"source":"start","target":"left","sourceHandle":"output"},
                  {"source":"start","target":"right","sourceHandle":"output"},
                  {"source":"left","target":"merge","sourceHandle":"output"},
                  {"source":"right","target":"merge","sourceHandle":"output"}
                ]}
                """);
        var steps = new ArrayList<ExecutionPlan.Step>();
        var input = json.createObjectNode().put("value", 7);
        var output = new ExecutionPlan().run(graph, input, steps::add);
        assertEquals(java.util.List.of("start", "left", "merge", "right"),
                steps.stream().map(ExecutionPlan.Step::id).toList());
        assertEquals(input, output.path("merge"));
    }
}
