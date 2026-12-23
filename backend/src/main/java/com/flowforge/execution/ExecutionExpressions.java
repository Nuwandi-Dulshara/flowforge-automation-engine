package com.flowforge.execution;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import java.math.BigDecimal;
import java.util.regex.Pattern;

final class ExecutionExpressions {
    private static final Pattern REFERENCE = Pattern.compile("\\{\\{\\s*([^{}]+?)\\s*}}");
    private static final Pattern SEGMENT = Pattern.compile("[A-Za-z0-9_-]{1,150}");
    private static final Pattern ARRAY_INDEX = Pattern.compile("\\[([0-9]{1,5})]");

    JsonNode resolve(String expression, JsonNode input, JsonNode variables, JsonNode routes) {
        if (expression.length() > 10_000) throw ExecutionPlan.invalid("Expression is too long.");
        var matcher = REFERENCE.matcher(expression);
        if (matcher.matches()) return reference(matcher.group(1), input, variables, routes);
        var expanded = new StringBuilder();
        while (matcher.find()) {
            var value = reference(matcher.group(1), input, variables, routes);
            matcher.appendReplacement(expanded, java.util.regex.Matcher.quoteReplacement(
                    value.isTextual() ? value.textValue() : value.toString()));
            if (expanded.length() > 32_768) throw ExecutionPlan.invalid("Expression result is too long.");
        }
        matcher.appendTail(expanded);
        if (expanded.length() > 32_768) throw ExecutionPlan.invalid("Expression result is too long.");
        return JsonNodeFactory.instance.textNode(expanded.toString());
    }

    boolean condition(JsonNode condition, JsonNode input, JsonNode variables, JsonNode routes, int depth) {
        if (!condition.isObject() || depth > 8) throw ExecutionPlan.invalid("Invalid condition group.");
        var children = condition.path("conditions");
        if (children.isMissingNode() || children.isNull() || (children.isArray() && children.isEmpty()
                && condition.hasNonNull("operator"))) {
            return compare(condition, input, variables, routes);
        }
        if (!children.isArray() || children.isEmpty() || children.size() > 16) {
            throw ExecutionPlan.invalid("Condition groups require between one and 16 conditions.");
        }
        return switch (condition.path("combinator").asText("AND").toUpperCase(java.util.Locale.ROOT)) {
            case "AND" -> {
                for (var child : children) if (!condition(child, input, variables, routes, depth + 1)) yield false;
                yield true;
            }
            case "OR" -> {
                for (var child : children) if (condition(child, input, variables, routes, depth + 1)) yield true;
                yield false;
            }
            case "NOT" -> {
                if (children.size() != 1) throw ExecutionPlan.invalid("A NOT group requires one condition.");
                yield !condition(children.get(0), input, variables, routes, depth + 1);
            }
            default -> throw ExecutionPlan.invalid("Unknown condition combinator.");
        };
    }

    private boolean compare(JsonNode condition, JsonNode input, JsonNode variables, JsonNode routes) {
        var left = operand(condition.path("leftOperand"), input, variables, routes);
        var right = operand(condition.path("rightOperand"), input, variables, routes);
        var operator = condition.path("operator").asText();
        var lhs = left.asText();
        var rhs = right.asText();
        try {
            return switch (operator) {
                case "EQUALS" -> equal(left, right);
                case "NOT_EQUALS" -> !equal(left, right);
                case "GREATER_THAN" -> new BigDecimal(lhs).compareTo(new BigDecimal(rhs)) > 0;
                case "GREATER_OR_EQUAL" -> new BigDecimal(lhs).compareTo(new BigDecimal(rhs)) >= 0;
                case "LESS_THAN" -> new BigDecimal(lhs).compareTo(new BigDecimal(rhs)) < 0;
                case "LESS_OR_EQUAL" -> new BigDecimal(lhs).compareTo(new BigDecimal(rhs)) <= 0;
                case "CONTAINS" -> lhs.contains(rhs);
                case "STARTS_WITH" -> lhs.startsWith(rhs);
                case "ENDS_WITH" -> lhs.endsWith(rhs);
                case "IS_EMPTY" -> empty(left);
                case "IS_NOT_EMPTY" -> !empty(left);
                case "IS_NULL" -> left.isNull();
                case "IS_NOT_NULL" -> !left.isNull();
                default -> throw ExecutionPlan.invalid("Unsupported comparison operator.");
            };
        } catch (NumberFormatException malformed) {
            throw ExecutionPlan.invalid("Numeric comparison requires numeric operands.");
        }
    }

    boolean equal(JsonNode left, JsonNode right) {
        if (left.isNull() || right.isNull() || left.isContainerNode() || right.isContainerNode()) {
            return left.equals(right);
        }
        return left.asText().equals(right.asText());
    }

    private boolean empty(JsonNode value) {
        return value.isNull() || (value.isContainerNode() && value.isEmpty())
                || (value.isTextual() && value.textValue().isEmpty());
    }

    private JsonNode operand(JsonNode value, JsonNode input, JsonNode variables, JsonNode routes) {
        if (value.isMissingNode()) return JsonNodeFactory.instance.textNode("");
        return value.isTextual() ? resolve(value.textValue(), input, variables, routes) : value;
    }

    private JsonNode reference(String reference, JsonNode input, JsonNode variables, JsonNode routes) {
        var parts = ARRAY_INDEX.matcher(reference.strip()).replaceAll(".$1").split("\\.", -1);
        if (parts.length > 24) throw ExecutionPlan.invalid("Variable reference is too deeply nested.");
        for (var part : parts) {
            if (!SEGMENT.matcher(part).matches()) throw ExecutionPlan.invalid("Invalid variable reference.");
        }
        var offset = 1;
        var value = switch (parts[0]) {
            case "input" -> input;
            case "loop" -> input.path("loop");
            case "variables" -> variables;
            case "nodes" -> {
                if (parts.length < 3 || !"output".equals(parts[2])) {
                    throw ExecutionPlan.invalid("Node references require a node ID and output.");
                }
                offset = 3;
                yield routes.path(parts[1]).path("value");
            }
            default -> throw ExecutionPlan.invalid("Unsupported variable reference.");
        };
        for (int i = offset; i < parts.length; i++) {
            if (value.isArray() && parts[i].matches("[0-9]{1,5}")) {
                value = value.path(Integer.parseInt(parts[i]));
            } else {
                value = value.path(parts[i]);
            }
        }
        if (value.isMissingNode()) throw ExecutionPlan.invalid("A referenced value was unavailable.");
        return value.deepCopy();
    }
}
