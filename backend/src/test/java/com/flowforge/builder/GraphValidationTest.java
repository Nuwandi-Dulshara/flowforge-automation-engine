package com.flowforge.builder;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.flowforge.common.ApiFailure;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class GraphValidationTest {
    private final ObjectMapper json = new ObjectMapper();
    private final GraphValidation validator;

    GraphValidationTest() throws Exception {
        validator = new GraphValidation(new NodeCatalogue(json));
    }

    @Test
    void acceptsAConnectedDesignAndReportsIncompleteDrafts() throws Exception {
        var graph = json.readTree("""
                {"schemaVersion":1,"nodes":[
                   {"id":"start","type":"MANUAL_TRIGGER","label":"Start","position":{"x":0,"y":0},"config":{}},
                   {"id":"log","type":"LOG_MESSAGE","label":"Log","position":{"x":1,"y":0},"config":{"message":"Hello"}}
                ],"edges":[{"id":"edge","source":"start","sourceHandle":"output","target":"log","targetHandle":"input"}]}
                """);
        assertTrue(validator.validate(graph).valid());
        var empty = json.readTree("{\"schemaVersion\":1,\"nodes\":[],\"edges\":[]}");
        assertFalse(validator.validate(empty).valid());
    }

    @Test
    void rejectsUnknownPortsCyclesAndCredentials() throws Exception {
        var graph = json.readTree("""
                {"schemaVersion":1,"nodes":[
                  {"id":"a","type":"LOG_MESSAGE","label":"A","position":{"x":0,"y":0},"config":{}},
                  {"id":"b","type":"LOG_MESSAGE","label":"B","position":{"x":1,"y":0},"config":{}}
                ],"edges":[
                 {"id":"one","source":"a","sourceHandle":"output","target":"b","targetHandle":"input"},
                 {"id":"two","source":"b","sourceHandle":"output","target":"a","targetHandle":"input"}]}
                """);
        assertEquals(422,assertThrows(ApiFailure.class,() -> validator.validate(graph)).status().value());
        ((com.fasterxml.jackson.databind.node.ObjectNode)graph.path("edges").get(0)).put("sourceHandle","invalid");
        assertEquals(422,assertThrows(ApiFailure.class,() -> validator.validate(graph)).status().value());
        ((com.fasterxml.jackson.databind.node.ObjectNode)graph.path("nodes").get(0).path("config")).put("password","value");
        assertEquals(422,assertThrows(ApiFailure.class,() -> validator.validate(graph)).status().value());
    }

    @Test
    void validatesRepresentativeGraphSizes() {
        for (int size : new int[]{10,50,100,250,500}) {
            var graph = json.createObjectNode().put("schemaVersion",1);
            var nodes = graph.putArray("nodes");
            var edges = graph.putArray("edges");
            for (int index=0; index<size; index++) {
                var node = nodes.addObject().put("id","n"+index).put("label","Step "+index)
                        .put("type",index==0 ? "MANUAL_TRIGGER" : "LOG_MESSAGE");
                node.putObject("position").put("x",index*30).put("y",0);
                var config = node.putObject("config");
                if (index>0) {
                    config.put("message","Example");
                    edges.addObject().put("id","e"+index).put("source","n"+(index-1)).put("target","n"+index)
                         .put("sourceHandle","output").put("targetHandle","input");
                }
            }
            long start = System.nanoTime();
            for (int repeat=0; repeat<10; repeat++) assertTrue(validator.validate(graph).valid());
            System.out.printf("Graph validation %,d nodes, mean over 10 runs %.2f ms%n",size,(System.nanoTime()-start)/10_000_000.0);
        }
    }
}
