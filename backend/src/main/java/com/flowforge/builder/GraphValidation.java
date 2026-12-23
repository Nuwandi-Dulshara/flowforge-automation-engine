package com.flowforge.builder;

import com.fasterxml.jackson.databind.JsonNode;
import com.flowforge.common.ApiFailure;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

@Component
public class GraphValidation {
    public record Issue(String code, String severity, String nodeId, String field, String message) {}
    public record Result(boolean valid, List<Issue> errors, java.time.Instant validatedAt) {}

    private static final Set<String> OPERATORS = Set.of("EQUALS", "NOT_EQUALS", "GREATER_THAN", "GREATER_OR_EQUAL",
            "LESS_THAN", "LESS_OR_EQUAL", "CONTAINS", "STARTS_WITH", "ENDS_WITH", "IS_EMPTY", "IS_NOT_EMPTY",
            "IS_NULL", "IS_NOT_NULL");
    private static final Set<String> SECRET_KEYS = Set.of("password","authorization","apikey","accesstoken",
            "refreshtoken","token","clientsecret","secret","cookie","setcookie","proxyauthorization");
    private final NodeCatalogue catalogue;

    public GraphValidation(NodeCatalogue catalogue) { this.catalogue = catalogue; }

    public Result validate(JsonNode graph) {
        if (graph == null || !graph.isObject()) throw malformed("Expected a workflow definition object.");
        if (graph.toString().getBytes(StandardCharsets.UTF_8).length > 2_097_152) {
            throw new ApiFailure(HttpStatus.PAYLOAD_TOO_LARGE,"DEFINITION_TOO_LARGE","Workflow definitions are limited to 2 MiB.");
        }
        if (!graph.path("schemaVersion").isIntegralNumber() || graph.path("schemaVersion").asInt() != 1) {
            throw malformed("Unsupported workflow schema version.");
        }
        inspectSecrets(graph, 0);
        var nodes = array(graph,"nodes",500,true);
        var edges = array(graph,"edges",2000,true);
        var notes = array(graph,"notes",500,false);
        var groups = array(graph,"groups",500,false);
        var issues = new ArrayList<Issue>();
        var elements = new HashSet<String>();
        var byId = new HashMap<String,JsonNode>();
        var types = new HashMap<String,NodeCatalogue.Type>();
        var triggers = new ArrayDeque<String>();
        for (var node : nodes) {
            var id = identity(node,elements);
            position(node.path("position"));
            text(node,"label",150,true);
            text(node,"description",500,false);
            text(node,"notes",10_000,false);
            if (node.has("enabled") && !node.get("enabled").isBoolean()) throw malformed("Enabled must be a boolean.");
            var type = catalogue.find(node.path("type").asText());
            if (type == null) throw malformed("Unsupported node type.");
            var config = node.path("config");
            if (!config.isObject()) throw malformed("Node configuration must be an object.");
            fields(type,config,id,issues);
            byId.put(id,node);
            types.put(id,type);
            if (type.inputs().isEmpty() && node.path("enabled").asBoolean(true)) triggers.add(id);
        }
        var outgoing = new HashMap<String,List<String>>();
        var indegree = new HashMap<String,Integer>();
        var paths = new HashSet<List<String>>();
        var usedPorts = new HashMap<String,Set<String>>();
        for (var edge : edges) {
            identity(edge,elements);
            text(edge,"label",150,false);
            var source = edge.path("source").asText();
            var target = edge.path("target").asText();
            var output = edge.path("sourceHandle").asText();
            var input = edge.path("targetHandle").asText();
            if (!types.containsKey(source) || !types.containsKey(target) || source.equals(target)
                    || !catalogue.outputs(types.get(source),byId.get(source).path("config")).contains(output)
                    || !types.get(target).inputs().contains(input)) throw malformed("An edge references an invalid node or port.");
            if (!paths.add(List.of(source,output,target,input))) throw malformed("Duplicate connection.");
            outgoing.computeIfAbsent(source, ignored -> new ArrayList<>()).add(target);
            indegree.merge(target,1,Integer::sum);
            usedPorts.computeIfAbsent(source,ignored -> new HashSet<>()).add(output);
        }
        var roots = new ArrayDeque<String>();
        byId.keySet().stream().filter(id -> !indegree.containsKey(id)).forEach(roots::add);
        if (walk(roots,outgoing,indegree).size() != byId.size()) throw malformed("Circular connections are unavailable.");
        if (triggers.isEmpty()) issue(issues,null,null,"Add an enabled trigger.");
        var reachable = walk(triggers,outgoing,null);
        for (var entry : byId.entrySet()) {
            var id = entry.getKey();
            if (!entry.getValue().path("enabled").asBoolean(true)) continue;
            if (!reachable.contains(id)) issue(issues,id,null,"Connect this node to an enabled trigger.");
            if (Set.of("IF_ELSE","SWITCH").contains(types.get(id).type())
                    && !usedPorts.getOrDefault(id,Set.of()).containsAll(catalogue.outputs(types.get(id),entry.getValue().path("config")))) {
                issue(issues,id,null,"Connect all branch outputs.");
            }
        }
        for (var note : notes) {
            identity(note,elements);
            position(note.path("position"));
            text(note,"content",10_000,true);
            dimensions(note);
        }
        var grouped = new HashSet<String>();
        for (var group : groups) {
            identity(group,elements);
            position(group.path("position"));
            text(group,"label",150,true);
            dimensions(group);
            for (var member : array(group,"members",500,true)) {
                if (!member.isTextual() || !byId.containsKey(member.textValue()) || !grouped.add(member.textValue())) {
                    throw malformed("Group membership must reference distinct nodes in this workflow.");
                }
            }
        }
        if (graph.has("viewport")) {
            var view = graph.get("viewport");
            position(view);
            number(view.path("zoom"),0.05,8);
        }
        return new Result(issues.isEmpty(),issues,java.time.Instant.now());
    }

    private void fields(NodeCatalogue.Type type, JsonNode config, String id, List<Issue> issues) {
        var fields = new HashMap<String,NodeCatalogue.Field>();
        type.fields().forEach(field -> fields.put(field.key(),field));
        config.properties().forEach(entry -> {
            var field = fields.get(entry.getKey());
            if (field == null) throw malformed("Unknown node configuration field.");
            var value = entry.getValue();
            switch (field.kind()) {
                case "number" -> number(value,0,86_400_000);
                case "boolean" -> { if (!value.isBoolean()) throw malformed("Expected a boolean parameter."); }
                case "json" -> { }
                default -> {
                    int limit = "lua".equals(field.kind()) ? 65_536 : 10_000;
                    if (!value.isTextual() || value.asText().getBytes(StandardCharsets.UTF_8).length > limit) {
                        throw malformed("Invalid text parameter or size.");
                    }
                    if ("operator".equals(field.kind()) && !OPERATORS.contains(value.asText())) throw malformed("Unknown comparison operator.");
                    if ("method".equals(field.kind()) && !Set.of("GET","POST","PUT","PATCH","DELETE","HEAD","OPTIONS").contains(value.asText())) {
                        throw malformed("Unsupported HTTP method.");
                    }
                    if ("variableName".equals(field.key()) && !value.asText().matches("[A-Za-z_][A-Za-z0-9_]{0,149}")) {
                        throw malformed("Use a valid variable name.");
                    }
                    if ("url".equals(field.key()) && config.path("connectionRef").asText().isBlank()) validateUrl(value.asText());
                    if (field.key().endsWith("Ref") && !value.asText().matches("[A-Za-z0-9_.:-]{1,150}")) throw malformed("Invalid reference format.");
                }
            }
        });
        if ("SWITCH".equals(type.type()) && config.has("cases") && (!config.get("cases").isArray() || config.get("cases").size() > 24)) {
            throw malformed("Switch cases require an array of at most 24 entries.");
        }
        var compound = "IF_ELSE".equals(type.type()) && config.path("conditions").isArray()
                && !config.path("conditions").isEmpty();
        for (var field : type.fields()) {
            var value = config.path(field.key());
            if (compound && ("leftOperand".equals(field.key()) || "operator".equals(field.key()))) continue;
            if ("subject".equals(field.key()) && !config.path("templateRef").asText().isBlank()) continue;
            if ("url".equals(field.key()) && config.hasNonNull("connectionRef")
                    && !config.path("connectionRef").asText().isBlank()) continue;
            if (field.required() && (value.isMissingNode() || value.isNull() || (value.isTextual() && value.asText().isBlank()))) {
                issue(issues,id,field.key(),"Enter a value for " + field.key() + ".");
            }
        }
    }

    private void validateUrl(String value) {
        if (value.isBlank()) return;
        value = value.replaceAll("\\{\\{[^{}]+}}", "expression");
        if ("expression".equals(value)) return;
        value = value.replaceAll("\\{[A-Za-z_][A-Za-z0-9_-]{0,63}}", "parameter");
        try {
            var uri = java.net.URI.create(value);
            if (uri.getHost()==null || (!"http".equalsIgnoreCase(uri.getScheme()) && !"https".equalsIgnoreCase(uri.getScheme())) || uri.getRawUserInfo()!=null) {
                throw malformed("Enter an HTTP or HTTPS URL without embedded credentials.");
            }
            if (uri.getQuery()!=null) {
                for (String pair : uri.getQuery().split("&")) {
                    var name = pair.split("=",2)[0].toLowerCase(java.util.Locale.ROOT).replaceAll("[^a-z]","");
                    if (SECRET_KEYS.contains(name)) throw malformed("Store credential references instead of URL secrets.");
                }
            }
        } catch (IllegalArgumentException invalid) {
            throw malformed("Enter an HTTP or HTTPS URL without embedded credentials.");
        }
    }

    private Set<String> walk(ArrayDeque<String> pending, Map<String,List<String>> outgoing, Map<String,Integer> indegree) {
        var visited = new HashSet<String>();
        while (!pending.isEmpty()) {
            var node = pending.remove();
            if (!visited.add(node)) continue;
            for (var target : outgoing.getOrDefault(node,List.of())) {
                if (indegree == null || indegree.merge(target,-1,Integer::sum) == 0) pending.add(target);
            }
        }
        return visited;
    }

    private void inspectSecrets(JsonNode node, int depth) {
        if (depth > 32) throw malformed("Definition nesting is too deep.");
        if (node.isObject()) node.properties().forEach(entry -> {
            if (SECRET_KEYS.contains(entry.getKey().toLowerCase(java.util.Locale.ROOT).replaceAll("[^a-z]",""))) {
                throw malformed("Store credential references instead of secrets.");
            }
        });
        for (var child : node) inspectSecrets(child,depth+1);
    }

    private JsonNode array(JsonNode parent, String key, int max, boolean required) {
        var value = parent.path(key);
        if (!required && value.isMissingNode()) return com.fasterxml.jackson.databind.node.JsonNodeFactory.instance.arrayNode();
        if (!value.isArray() || value.size() > max) throw malformed("Invalid or oversized " + key + " array.");
        return value;
    }

    private String identity(JsonNode value, Set<String> ids) {
        var id = value.path("id").asText();
        if (!id.matches("[A-Za-z0-9_-]{1,100}") || !ids.add(id)) throw malformed("Invalid or duplicate graph identifier.");
        return id;
    }

    private void position(JsonNode value) {
        number(value.path("x"),-1_000_000,1_000_000);
        number(value.path("y"),-1_000_000,1_000_000);
    }

    private void dimensions(JsonNode value) {
        for (var key : List.of("width","height")) if (value.has(key)) number(value.get(key),40,20_000);
    }

    private void number(JsonNode value, double min, double max) {
        if (!value.isNumber() || !Double.isFinite(value.asDouble()) || value.asDouble()<min || value.asDouble()>max) {
            throw malformed("A numeric value is outside the supported range.");
        }
    }

    private void text(JsonNode node, String key, int limit, boolean required) {
        if (!required && !node.has(key)) return;
        if (!node.path(key).isTextual() || node.path(key).asText().length()>limit) throw malformed("Invalid " + key + ".");
    }

    private void issue(List<Issue> issues, String node, String field, String message) {
        issues.add(new Issue("INCOMPLETE_DESIGN","ERROR",node,field,message));
    }

    private ApiFailure malformed(String message) {
        return new ApiFailure(HttpStatus.UNPROCESSABLE_ENTITY,"INVALID_DEFINITION",message);
    }
}

