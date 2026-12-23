package com.flowforge.execution;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.flowforge.common.ApiFailure;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

@Component
class ExecutionPlan {
    private final DataTransforms transforms = new DataTransforms();
    private final ExecutionExpressions expressions = new ExecutionExpressions();
    private final Map<String, Handler> handlers = Map.ofEntries(
            Map.entry("MANUAL_TRIGGER", this::pass),
            Map.entry("WEBHOOK_TRIGGER", this::pass),
            Map.entry("SCHEDULE_TRIGGER", this::pass),
            Map.entry("JSON_PARSER", (config, input, vars, routes) ->
                    data(transforms.parseJson(source(config, input.getFirst(), vars, routes)))),
            Map.entry("CSV_PARSER", (config, input, vars, routes) ->
                    data(transforms.parseCsv(source(config, input.getFirst(), vars, routes), transforms.delimiter(config)))),
            Map.entry("CSV_TO_JSON", (config, input, vars, routes) ->
                    data(transforms.parseCsv(source(config, input.getFirst(), vars, routes), transforms.delimiter(config)))),
            Map.entry("DATA_FILTER", this::filterData),
            Map.entry("STRING_TRANSFORMATION", (config, input, vars, routes) ->
                    data(transforms.bounded(ScalarTransforms.string(scalar(config.path("value"), input.getFirst(), vars, routes), config)))),
            Map.entry("MATHEMATICAL_TRANSFORMATION", (config, input, vars, routes) ->
                    data(ScalarTransforms.math(scalar(config.path("value"), input.getFirst(), vars, routes),
                            scalar(config.path("operand"), input.getFirst(), vars, routes), config))),
            Map.entry("DATE_TRANSFORMATION", (config, input, vars, routes) ->
                    data(ScalarTransforms.date(scalar(config.path("value"), input.getFirst(), vars, routes),
                            scalar(config.path("operand"), input.getFirst(), vars, routes), config))),
            Map.entry("DATA_TYPE_CONVERSION", (config, input, vars, routes) ->
                    data(transforms.bounded(ScalarTransforms.convert(scalar(config.path("value"), input.getFirst(), vars, routes),
                            config, transforms)))),
            Map.entry("DATA_VALIDATION", this::validateData),
            Map.entry("DATASET_SPLIT", (config, input, vars, routes) -> data(transforms.split(input.getFirst(), config))),
            Map.entry("DATASET_MERGE", (config, input, vars, routes) -> data(transforms.join(input.getFirst(), config))),
            Map.entry("JSON_TO_CSV", (config, input, vars, routes) ->
                    data(transforms.exportCsv(input.getFirst(), transforms.delimiter(config)))),
            Map.entry("MAP", this::mapData),
            Map.entry("SORT", (config, input, vars, routes) -> data(transforms.sort(input.getFirst(),
                    config.path("field").asText(), config.path("direction").asText("ASC")))),
            Map.entry("AGGREGATE", (config, input, vars, routes) -> data(transforms.aggregate(input.getFirst(),
                    config.path("field").asText(), config.path("operation").asText()))),
            Map.entry("REMOVE_DUPLICATES", (config, input, vars, routes) ->
                    data(transforms.distinct(input.getFirst(), config.path("field").asText()))),
            Map.entry("LOG_MESSAGE", this::pass),
            Map.entry("STOP_WORKFLOW", this::pass),
            Map.entry("SET_VARIABLE", this::setVariable),
            Map.entry("GENERATE_UUID", this::generateUuid),
            Map.entry("IF_ELSE", this::branch),
            Map.entry("SWITCH", this::switchBranch),
            Map.entry("FILTER", this::filter),
            Map.entry("MERGE", this::merge),
            Map.entry("LUA_SCRIPT", this::externalOnly),
            Map.entry("HTTP_REQUEST", this::externalOnly),
            Map.entry("SEND_WEBHOOK", this::externalOnly),
            Map.entry("SEND_EMAIL", this::externalOnly),
            Map.entry("EXECUTE_ANOTHER_WORKFLOW", this::externalOnly),
            Map.entry("LOOP", this::externalOnly),
            Map.entry("PARALLEL", this::externalOnly));

    private interface Handler {
        Route execute(JsonNode configuration, List<JsonNode> inputs, ObjectNode variables, ObjectNode routes);
    }
    record Link(String source, String target, String port) {}
    record Step(String id, String name, String type, String status, JsonNode output, String message) {}
    record Route(JsonNode value, String port) {}
    record PlannedNode(JsonNode definition, List<Link> incoming, List<Link> outgoing) {}
    record Advance(Step step, boolean terminal) {}

    void validate(JsonNode graph) {
        validate(graph, "MANUAL_TRIGGER");
    }

    void validate(JsonNode graph, String trigger) {
        var triggers = 0;
        for (var node : graph.path("nodes")) {
            if (!node.path("enabled").asBoolean(true)) continue;
            var type = node.path("type").asText();
            if (!handlers.containsKey(type)) {
                throw invalid("Node " + node.path("label").asText() + " is unavailable for execution.");
            }
            var config = node.path("config");
            if (isTrigger(type)) {
                if (!trigger.equals(type)) throw invalid("The enabled trigger does not match the execution source.");
                triggers++;
                if (config.hasNonNull("inputSchema") || config.hasNonNull("requestSchema")) {
                    throw invalid("Custom trigger schemas are unavailable.");
                }
            }
            if ("LUA_SCRIPT".equals(type)) ExecutionRetry.from(config);
            if ("HTTP_REQUEST".equals(type) || "SEND_WEBHOOK".equals(type)) ExecutionRetry.http(config);
        }
        if (triggers != 1) throw invalid("Add exactly one enabled trigger for this execution source.");
    }

    JsonNode run(JsonNode graph, JsonNode input, java.util.function.Consumer<Step> record) {
        var sequence = sequence(graph);
        var checkpoint = checkpoint();
        for (int index = 0; index < sequence.size(); index++) {
            var node = next(sequence, index, input, checkpoint);
            var progress = advance(node, input, checkpoint);
            record.accept(progress.step());
            if ("FAILED".equals(progress.step().status())) throw invalid(progress.step().message());
            completed(checkpoint, progress.step());
        }
        return checkpoint.path("outputs");
    }

    JsonNode previewTransformation(String type, JsonNode config, JsonNode input) {
        if (type == null || !java.util.Set.of("JSON_PARSER", "CSV_PARSER", "CSV_TO_JSON", "JSON_TO_CSV", "MAP",
                "SORT", "AGGREGATE", "REMOVE_DUPLICATES", "DATA_FILTER", "DATA_VALIDATION", "DATASET_SPLIT",
                "DATASET_MERGE", "STRING_TRANSFORMATION", "MATHEMATICAL_TRANSFORMATION", "DATE_TRANSFORMATION",
                "DATA_TYPE_CONVERSION").contains(type) || config == null || !config.isObject() || input == null) {
            throw invalid("Invalid transformation preview request.");
        }
        var checkpoint = checkpoint();
        return handlers.get(type).execute(config, List.of(input), (ObjectNode) checkpoint.path("variables"),
                (ObjectNode) checkpoint.path("routes")).value();
    }

    private static boolean isTrigger(String type) {
        return switch (type) {
            case "MANUAL_TRIGGER", "WEBHOOK_TRIGGER", "SCHEDULE_TRIGGER" -> true;
            default -> false;
        };
    }

    private Route data(JsonNode output) {
        return new Route(output, "output");
    }

    private JsonNode source(JsonNode config, JsonNode input, JsonNode variables, JsonNode routes) {
        var source = config.path("source").asText();
        return source.isBlank() ? input : source.contains("{{")
                ? expressions.resolve(source, input, variables, routes) : JsonNodeFactory.instance.textNode(source);
    }

    private JsonNode scalar(JsonNode configuration, JsonNode input, JsonNode variables, JsonNode routes) {
        if (configuration.isMissingNode()) return input;
        if (configuration.isTextual() && configuration.textValue().contains("{{")) {
            return expressions.resolve(configuration.textValue(), input, variables, routes);
        }
        return configuration;
    }

    private Route filterData(JsonNode config, List<JsonNode> inputs, ObjectNode variables, ObjectNode routes) {
        var output = JsonNodeFactory.instance.arrayNode();
        var conditions = config.path("conditions");
        if (conditions.isArray()) {
            var group = JsonNodeFactory.instance.objectNode().put("combinator", config.path("combinator").asText("AND"));
            var checks = group.putArray("conditions");
            for (var condition : conditions) {
                var copy = checks.addObject();
                var field = condition.path("field").asText();
                if (field.isBlank()) throw invalid("Choose a field for every filter condition.");
                copy.put("leftOperand", "{{input." + field + "}}");
                copy.set("operator", condition.path("operator"));
                copy.set("rightOperand", condition.path("value"));
            }
            conditions = group;
        }
        for (var row : transforms.rows(inputs.getFirst())) {
            if (expressions.condition(conditions, row, variables, routes, 0)) output.add(row);
        }
        return data(transforms.bounded(output));
    }

    private Route validateData(JsonNode config, List<JsonNode> inputs, ObjectNode variables, ObjectNode routes) {
        var rules = config.hasNonNull("rules") ? config.path("rules") : config.path("schema").path("rules");
        var result = transforms.validate(inputs.getFirst(), rules);
        if (result.path("valid").asBoolean()) return data(result);
        return switch (config.path("onFailure").asText("STOP")) {
            case "CONTINUE" -> data(result);
            case "ERROR_BRANCH" -> new Route(result, "error");
            case "STOP" -> throw invalid("Data validation failed. Choose Continue or Error Branch to inspect field errors.");
            default -> throw invalid("Invalid data validation failure policy.");
        };
    }

    private Route mapData(JsonNode config, List<JsonNode> inputs, ObjectNode variables, ObjectNode routes) {
        var mappings = config.path("mappings");
        if (!mappings.isArray() || mappings.isEmpty() || mappings.size() > 100) {
            throw invalid("Configure between one and 100 field mappings.");
        }
        var input = inputs.getFirst();
        if (!input.isArray()) return data(transforms.bounded(mapRecord(input, mappings)));
        var output = JsonNodeFactory.instance.arrayNode();
        int size = 0;
        for (var item : transforms.rows(input)) {
            var row = mapRecord(item, mappings);
            size += row.toString().length() + 1;
            if (size > 65_536) throw invalid("Mapping output exceeds its size limit.");
            output.add(row);
        }
        return data(transforms.bounded(output));
    }

    private JsonNode mapRecord(JsonNode input, JsonNode mappings) {
        var output = JsonNodeFactory.instance.objectNode();
        for (var entry : mappings) {
            var source = entry.path("source").asText();
            var target = entry.path("target").asText();
            if (source.isBlank() || target.isBlank() || target.length() > 150 || output.has(target)) {
                throw invalid("Each field mapping requires a source and a unique target.");
            }
            output.set(target, transforms.field(input, source));
        }
        return output;
    }

    JsonNode resolveIntegration(JsonNode config, JsonNode input, ObjectNode checkpoint, String executionId) {
        var variables = checkpoint.path("variables");
        var routes = checkpoint.path("routes");
        var result = (ObjectNode) config.deepCopy();
        for (var key : List.of("url", "query", "pathParameters", "headers", "body", "jsonBody", "recipient", "cc", "bcc", "subject", "attachments", "eventId")) {
            if (config.has(key)) result.set(key, resolveIntegrationValue(config.get(key), input, variables, routes, executionId));
        }
        return result;
    }

    private JsonNode resolveIntegrationValue(JsonNode node, JsonNode input, JsonNode variables, JsonNode routes,
            String executionId) {
        if (node.isTextual()) {
            var text = node.textValue().replaceAll("\\{\\{\\s*execution\\.id\\s*}}", executionId);
            return text.contains("{{") ? expressions.resolve(text, input, variables, routes)
                    : JsonNodeFactory.instance.textNode(text);
        }
        if (node.isObject()) {
            var result = JsonNodeFactory.instance.objectNode();
            node.properties().forEach(field -> result.set(field.getKey(),
                    resolveIntegrationValue(field.getValue(), input, variables, routes, executionId)));
            return result;
        }
        if (node.isArray()) {
            var result = JsonNodeFactory.instance.arrayNode();
            node.forEach(item -> result.add(resolveIntegrationValue(item, input, variables, routes, executionId)));
            return result;
        }
        return node;
    }

    ObjectNode checkpoint() {
        var value = JsonNodeFactory.instance.objectNode().put("stopped", false);
        value.putObject("routes");
        value.putObject("outputs");
        value.putObject("variables");
        value.putArray("completed");
        return value;
    }

    List<PlannedNode> sequence(JsonNode graph) {
        var nodes = new LinkedHashMap<String, JsonNode>();
        var incoming = new HashMap<String, List<Link>>();
        var outgoing = new HashMap<String, List<Link>>();
        var remaining = new HashMap<String, Integer>();
        for (var node : graph.path("nodes")) nodes.put(node.path("id").asText(), node);
        for (var edge : graph.path("edges")) {
            var link = new Link(edge.path("source").asText(), edge.path("target").asText(),
                    edge.path("sourceHandle").asText());
            incoming.computeIfAbsent(link.target(), ignored -> new ArrayList<>()).add(link);
            outgoing.computeIfAbsent(link.source(), ignored -> new ArrayList<>()).add(link);
            remaining.merge(link.target(), 1, Integer::sum);
        }
        var ready = new ArrayDeque<String>();
        nodes.keySet().stream().filter(id -> !remaining.containsKey(id)).forEach(ready::add);
        var sequence = new ArrayList<PlannedNode>();
        while (!ready.isEmpty()) {
            var id = ready.remove();
            var links = outgoing.getOrDefault(id, List.of());
            sequence.add(new PlannedNode(nodes.get(id), incoming.getOrDefault(id, List.of()), links));
            for (var link : links) {
                if (remaining.merge(link.target(), -1, Integer::sum) == 0) ready.add(link.target());
            }
        }
        return sequence;
    }

    Advance advance(PlannedNode planned, JsonNode input, ObjectNode checkpoint) {
        var node = planned.definition();
        var id = node.path("id").asText();
        var name = node.path("label").asText();
        var type = node.path("type").asText();
        var config = node.path("config");
        var routes = (ObjectNode) checkpoint.path("routes");
        var variables = (ObjectNode) checkpoint.path("variables");
        var values = inputs(planned, input, checkpoint);
        if (values.isEmpty()) {
            return new Advance(new Step(id, name, type, "SKIPPED", null, null), false);
        }
        try {
            if (values.size() > 1 && !"MERGE".equals(type)) {
                throw invalid("Multiple active inputs require a merge node.");
            }
            var route = handlers.get(type).execute(config, values, variables, routes);
            var message = "LOG_MESSAGE".equals(type)
                    ? expressions.resolve(config.path("message").asText(), values.getFirst(), variables, routes).asText() : null;
            return complete(planned, checkpoint, route, message);
        } catch (ApiFailure failure) {
            return new Advance(new Step(id, name, type, "FAILED", null, failure.getMessage()), true);
        }
    }

    List<JsonNode> inputs(PlannedNode planned, JsonNode input, ObjectNode checkpoint) {
        var node = planned.definition();
        if (checkpoint.path("stopped").asBoolean() || !node.path("enabled").asBoolean(true)) return List.of();
        if (isTrigger(node.path("type").asText())) return List.of(input);
        var routes = checkpoint.path("routes");
        return planned.incoming().stream().filter(link -> routes.path(link.source()).path("port").asText().equals(link.port()))
                .map(link -> routes.path(link.source()).path("value")).toList();
    }

    PlannedNode next(List<PlannedNode> sequence, int index, JsonNode input, ObjectNode checkpoint) {
        if (!checkpoint.has("completed")) {
            var recovered = checkpoint.putArray("completed");
            for (int previous = 0; previous < index; previous++) {
                recovered.add(sequence.get(previous).definition().path("id").asText());
            }
        }
        var completed = new java.util.HashSet<String>();
        for (var id : checkpoint.path("completed")) completed.add(id.asText());
        PlannedNode first = null;
        for (var planned : sequence) {
            var node = planned.definition();
            if (completed.contains(node.path("id").asText())) continue;
            if (first == null) first = planned;
            if ("MERGE".equals(node.path("type").asText())
                    && "FIRST".equalsIgnoreCase(node.path("config").path("strategy").asText().strip())
                    && !inputs(planned, input, checkpoint).isEmpty()) return planned;
        }
        return java.util.Objects.requireNonNull(first, "No pending node matches the checkpoint.");
    }

    void completed(ObjectNode checkpoint, Step step) {
        ((com.fasterxml.jackson.databind.node.ArrayNode) checkpoint.path("completed")).add(step.id());
    }

    Advance completeExternal(PlannedNode planned, ObjectNode checkpoint, JsonNode output, String error) {
        if (error == null) return complete(planned, checkpoint, new Route(output, "output"), null);
        var node = planned.definition();
        return new Advance(new Step(node.path("id").asText(), node.path("label").asText(), node.path("type").asText(),
                "FAILED", null, error), true);
    }

    JsonNode mapValues(JsonNode mapping, JsonNode input, ObjectNode context) {
        if (mapping.isMissingNode() || mapping.isNull()) return input;
        if (!mapping.isObject() || mapping.size() > 50) throw invalid("Mappings must be JSON objects with at most 50 fields.");
        var mapped = JsonNodeFactory.instance.objectNode();
        for (var field : mapping.properties()) {
            var value = field.getValue();
            mapped.set(field.getKey(), value.isTextual()
                    ? expressions.resolve(value.textValue(), input, context.path("variables"), context.path("routes"))
                    : value);
        }
        return mapped;
    }

    JsonNode resolve(String expression, JsonNode input, ObjectNode context) {
        return expressions.resolve(expression, input, context.path("variables"), context.path("routes"));
    }

    boolean condition(JsonNode expression, JsonNode input, ObjectNode context) {
        return expressions.condition(expression, input, context.path("variables"), context.path("routes"), 0);
    }

    private Advance complete(PlannedNode planned, ObjectNode checkpoint, Route route, String message) {
        var node = planned.definition();
        var id = node.path("id").asText();
        var type = node.path("type").asText();
        ((ObjectNode) checkpoint.path("routes")).putObject(id).put("port", route.port()).set("value", route.value());
        if ("STOP_WORKFLOW".equals(type)) checkpoint.put("stopped", true);
        if (!route.port().isEmpty() && planned.outgoing().stream().noneMatch(link -> link.port().equals(route.port()))) {
            ((ObjectNode) checkpoint.path("outputs")).set(id, route.value());
        }
        return new Advance(new Step(id, node.path("label").asText(), type, "SUCCESS", route.value(), message), false);
    }

    private Route externalOnly(JsonNode config, List<JsonNode> inputs, ObjectNode variables, ObjectNode routes) {
        throw invalid("This node requires its execution worker and one active input.");
    }

    private Route pass(JsonNode config, List<JsonNode> inputs, ObjectNode variables, ObjectNode routes) {
        return new Route(inputs.getFirst(), "output");
    }

    private Route setVariable(JsonNode config, List<JsonNode> inputs, ObjectNode variables, ObjectNode routes) {
        var expression = config.path("sourceExpression").asText();
        var value = inputs.getFirst();
        variables.set(config.path("variableName").asText(),
                expressions.resolve(expression.isBlank() ? config.path("value").asText() : expression,
                        value, variables, routes));
        return new Route(value, "output");
    }

    private Route generateUuid(JsonNode config, List<JsonNode> inputs, ObjectNode variables, ObjectNode routes) {
        var generated = JsonNodeFactory.instance.textNode(java.util.UUID.randomUUID().toString());
        var name = config.path("variableName").asText();
        if (!name.isBlank()) variables.set(name, generated);
        return new Route(generated, "output");
    }

    private Route branch(JsonNode config, List<JsonNode> inputs, ObjectNode variables, ObjectNode routes) {
        var value = inputs.getFirst();
        return new Route(value, Boolean.toString(expressions.condition(config, value, variables, routes, 0)));
    }

    private Route switchBranch(JsonNode config, List<JsonNode> inputs, ObjectNode variables, ObjectNode routes) {
        var input = inputs.getFirst();
        var value = expressions.resolve(config.path("expression").asText(), input, variables, routes);
        var cases = config.path("cases");
        for (int i = 0; i < cases.size(); i++) {
            var candidate = cases.get(i);
            if (candidate.isObject() && candidate.has("value")) candidate = candidate.get("value");
            if (expressions.equal(value, candidate)) return new Route(input, "case-" + i);
        }
        return new Route(input, "default");
    }

    private Route filter(JsonNode config, List<JsonNode> inputs, ObjectNode variables, ObjectNode routes) {
        var input = inputs.getFirst();
        var result = expressions.resolve(config.path("expression").asText(), input, variables, routes);
        if (!result.isBoolean() && !List.of("true", "false").contains(result.asText())) {
            throw invalid("Filter expressions must resolve to true or false.");
        }
        return new Route(input, result.asBoolean() ? "output" : "");
    }

    private Route merge(JsonNode config, List<JsonNode> inputs, ObjectNode variables, ObjectNode routes) {
        var strategy = config.path("strategy").asText().strip().toUpperCase(java.util.Locale.ROOT);
        return switch (strategy) {
            case "FIRST" -> new Route(inputs.getFirst(), "output");
            case "", "ALL", "COMBINE" -> new Route(JsonNodeFactory.instance.arrayNode().addAll(inputs), "output");
            default -> throw invalid("Unknown merge strategy.");
        };
    }

    static ApiFailure invalid(String message) {
        return new ApiFailure(HttpStatus.UNPROCESSABLE_ENTITY, "EXECUTION_VALIDATION", message);
    }
}
