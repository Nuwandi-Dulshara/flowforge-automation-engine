package com.flowforge.execution;

import com.fasterxml.jackson.core.StreamReadConstraints;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.MathContext;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;

final class DataTransforms {
    private static final JsonNodeFactory JSON = JsonNodeFactory.instance;
    private static final int MAX_DATA = 65_536;
    private static final int MAX_ROWS = 1_000;
    private static final int MAX_COLUMNS = 100;
    private final ObjectMapper parser = new ObjectMapper()
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .enable(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY)
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS);

    DataTransforms() {
        parser.getFactory().setStreamReadConstraints(StreamReadConstraints.builder().maxNestingDepth(32)
                .maxStringLength(MAX_DATA).maxNumberLength(128).build());
    }

    JsonNode parseJson(JsonNode source) {
        if (!source.isTextual()) return bounded(source);
        var text = source.textValue();
        if (text.isBlank() || text.length() > MAX_DATA) throw ExecutionPlan.invalid("Invalid JSON source size.");
        try {
            return bounded(parser.readTree(text));
        } catch (IOException malformed) {
            throw ExecutionPlan.invalid("Invalid JSON source.");
        }
    }

    JsonNode parseCsv(JsonNode source, char delimiter) {
        if (!source.isTextual() || source.textValue().length() > MAX_DATA) throw ExecutionPlan.invalid("Invalid CSV source.");
        var text = source.textValue();
        var output = JSON.arrayNode();
        var fields = new ArrayList<String>();
        var field = new StringBuilder();
        List<String> headers = null;
        boolean quoted = false;
        boolean closed = false;
        for (int index = text.startsWith("\uFEFF") ? 1 : 0; index <= text.length(); index++) {
            boolean end = index == text.length();
            char character = end ? '\n' : text.charAt(index);
            if (quoted) {
                if (end) throw ExecutionPlan.invalid("A CSV quoted field is unterminated.");
                if (character != '"') field.append(character);
                else if (index + 1 < text.length() && text.charAt(index + 1) == '"') {
                    field.append('"');
                    index++;
                } else {
                    quoted = false;
                    closed = true;
                }
                continue;
            }
            if (character == delimiter || character == '\r' || character == '\n') {
                if (end && fields.isEmpty() && field.isEmpty() && !closed) break;
                fields.add(field.toString());
                if (fields.size() > MAX_COLUMNS) throw ExecutionPlan.invalid("CSV has too many columns.");
                field.setLength(0);
                closed = false;
                if (character == delimiter) continue;
                if (character == '\r' && index + 1 < text.length() && text.charAt(index + 1) == '\n') index++;
                if (headers == null) {
                    if (fields.stream().anyMatch(String::isBlank) || new HashSet<>(fields).size() != fields.size()) {
                        throw ExecutionPlan.invalid("CSV headers must be non-empty and unique.");
                    }
                    headers = List.copyOf(fields);
                } else {
                    if (fields.size() != headers.size() || output.size() >= MAX_ROWS) {
                        throw ExecutionPlan.invalid("CSV has an invalid row width or exceeds the row limit.");
                    }
                    var row = output.addObject();
                    for (int column = 0; column < fields.size(); column++) row.put(headers.get(column), fields.get(column));
                }
                fields.clear();
            } else if (character == '"' && field.isEmpty() && !closed) {
                quoted = true;
            } else {
                if (closed || character == '"') throw ExecutionPlan.invalid("Invalid CSV quoting.");
                field.append(character);
            }
        }
        return bounded(output);
    }

    JsonNode exportCsv(JsonNode input, char delimiter) {
        var columns = new LinkedHashSet<String>();
        var rows = rows(input);
        for (var item : rows) {
            if (!item.isObject()) throw ExecutionPlan.invalid("CSV export requires a dataset of objects.");
            item.properties().forEach(entry -> columns.add(entry.getKey()));
            if (columns.size() > MAX_COLUMNS) throw ExecutionPlan.invalid("CSV has too many columns.");
        }
        if (columns.isEmpty()) return JSON.textNode("");
        var csv = new StringBuilder();
        writeCsv(csv, List.copyOf(columns), delimiter);
        for (var item : rows) {
            var values = columns.stream().map(column -> {
                var value = item.path(column);
                if (value.isMissingNode() || value.isNull()) return "";
                return value.isContainerNode() ? value.toString() : value.asText();
            }).toList();
            writeCsv(csv, values, delimiter);
        }
        return JSON.textNode(csv.toString());
    }

    private void writeCsv(StringBuilder csv, List<String> values, char delimiter) {
        for (int index = 0; index < values.size(); index++) {
            if (index > 0) csv.append(delimiter);
            var value = values.get(index);
            var trimmed = value.stripLeading();
            if (value.startsWith("\t") || value.startsWith("\r") || value.startsWith("\n")
                    || !trimmed.isEmpty() && "=+-@".indexOf(trimmed.charAt(0)) >= 0) value = "'" + value;
            csv.append('"').append(value.replace("\"", "\"\"")).append('"');
            if (csv.length() > MAX_DATA) throw ExecutionPlan.invalid("CSV output exceeds its size limit.");
        }
        csv.append("\r\n");
    }

    JsonNode distinct(JsonNode input, String field) {
        var seen = new HashSet<JsonNode>();
        var output = JSON.arrayNode();
        for (var row : rows(input)) if (seen.add(field(row, field))) output.add(row);
        return bounded(output);
    }

    JsonNode sort(JsonNode input, String field, String direction) {
        var sorted = rows(input);
        if (!List.of("ASC", "DESC").contains(direction)) throw ExecutionPlan.invalid("Invalid sort direction.");
        Comparator<JsonNode> comparator = Comparator.comparing(row -> field(row, field), this::compare);
        sorted.sort("DESC".equals(direction) ? comparator.reversed() : comparator);
        return bounded(JSON.arrayNode().addAll(sorted));
    }

    private int compare(JsonNode left, JsonNode right) {
        if (left.isNull() || right.isNull()) return Boolean.compare(left.isNull(), right.isNull());
        if (left.isNumber() && right.isNumber()) return left.decimalValue().compareTo(right.decimalValue());
        if (left.isNumber() || right.isNumber()) return Boolean.compare(right.isNumber(), left.isNumber());
        return left.asText().compareTo(right.asText());
    }

    JsonNode aggregate(JsonNode input, String field, String operation) {
        var rows = rows(input);
        if ("COUNT".equals(operation)) return JSON.numberNode(rows.size());
        if (!List.of("SUM", "AVERAGE", "MIN", "MAX").contains(operation)) {
            throw ExecutionPlan.invalid("Unsupported aggregation.");
        }
        if (rows.isEmpty()) return "SUM".equals(operation) ? JSON.numberNode(0) : JSON.nullNode();
        BigDecimal result = null;
        for (var row : rows) {
            var value = field(row, field);
            BigDecimal number;
            try {
                if (value.asText().length() > 128) throw new NumberFormatException();
                number = new BigDecimal(value.asText(), MathContext.DECIMAL128);
                if (Math.abs((long) number.scale()) > 1000) throw new NumberFormatException();
            } catch (NumberFormatException malformed) {
                throw ExecutionPlan.invalid("Aggregation requires bounded numeric values.");
            }
            result = result == null ? number : switch (operation) {
                case "MIN" -> result.min(number);
                case "MAX" -> result.max(number);
                default -> result.add(number, MathContext.DECIMAL128);
            };
        }
        if ("AVERAGE".equals(operation)) result = result.divide(BigDecimal.valueOf(rows.size()), MathContext.DECIMAL128);
        return JSON.numberNode(result);
    }

    JsonNode split(JsonNode input, JsonNode config) {
        var groups = JSON.arrayNode();
        var rows = rows(input);
        var mode = config.path("mode").asText("BATCH");
        if ("FIELD".equals(mode)) {
            var values = new java.util.LinkedHashMap<JsonNode, com.fasterxml.jackson.databind.node.ArrayNode>();
            var field = config.path("field").asText();
            if (field.isBlank()) throw ExecutionPlan.invalid("Choose a grouping field.");
            for (var row : rows) values.computeIfAbsent(field(row, field), ignored -> JSON.arrayNode()).add(row);
            values.forEach((key, items) -> groups.addObject().setAll(java.util.Map.of("key", key, "items", items)));
        } else if ("BATCH".equals(mode) || "ITEMS".equals(mode)) {
            var size = "ITEMS".equals(mode) ? 1 : config.path("batchSize").asInt(100);
            if (size < 1 || size > MAX_ROWS) throw ExecutionPlan.invalid("Invalid batch size.");
            for (int offset = 0; offset < rows.size(); offset += size) {
                var batch = rows.subList(offset, Math.min(rows.size(), offset + size));
                groups.add("ITEMS".equals(mode) ? batch.getFirst() : JSON.arrayNode().addAll(batch));
            }
        } else throw ExecutionPlan.invalid("Unsupported dataset split mode.");
        return bounded(groups);
    }

    JsonNode join(JsonNode input, JsonNode config) {
        var left = input.path("left");
        var right = input.path("right");
        var mode = config.path("mode").asText("APPEND");
        if ("OBJECTS".equals(mode)) {
            if (!left.isObject() || !right.isObject()) throw ExecutionPlan.invalid("Provide two objects to merge.");
            var result = JSON.objectNode();
            result.setAll((com.fasterxml.jackson.databind.node.ObjectNode) left);
            for (var entry : right.properties()) {
                if (result.has(entry.getKey())) throw ExecutionPlan.invalid("Object merge contains a conflicting field.");
                result.set(entry.getKey(), entry.getValue());
            }
            return bounded(result);
        }
        var first = rows(left);
        var second = rows(right);
        if ("APPEND".equals(mode)) {
            if (first.size() + second.size() > MAX_ROWS) throw ExecutionPlan.invalid("Merged dataset contains too many records.");
            return bounded(JSON.arrayNode().addAll(first).addAll(second));
        }
        if (!List.of("INNER", "LEFT", "RIGHT", "FULL").contains(mode)) throw ExecutionPlan.invalid("Unsupported join mode.");
        var leftKeys = index(first, config.path("leftField").asText());
        var rightKeys = index(second, config.path("rightField").asText());
        var keys = new LinkedHashSet<JsonNode>();
        if (!"RIGHT".equals(mode)) keys.addAll(leftKeys.keySet());
        if ("RIGHT".equals(mode) || "FULL".equals(mode)) keys.addAll(rightKeys.keySet());
        var output = JSON.arrayNode();
        for (var key : keys) {
            var a = leftKeys.get(key);
            var b = rightKeys.get(key);
            if (("INNER".equals(mode) && (a == null || b == null)) || ("LEFT".equals(mode) && a == null)
                    || ("RIGHT".equals(mode) && b == null)) continue;
            if (output.size() >= MAX_ROWS) throw ExecutionPlan.invalid("Joined dataset contains too many records.");
            var row = output.addObject();
            row.set("left", a == null ? JSON.nullNode() : a);
            row.set("right", b == null ? JSON.nullNode() : b);
        }
        return bounded(output);
    }

    private java.util.Map<JsonNode, JsonNode> index(List<JsonNode> rows, String field) {
        if (field.isBlank()) throw ExecutionPlan.invalid("Choose join fields for both datasets.");
        var index = new java.util.LinkedHashMap<JsonNode, JsonNode>();
        for (var row : rows) {
            var key = field(row, field);
            if (!(key.isTextual() || key.isNumber() || key.isBoolean()) || index.putIfAbsent(key, row) != null) {
                throw ExecutionPlan.invalid("Join keys must be unique scalar values.");
            }
        }
        return index;
    }

    JsonNode validate(JsonNode input, JsonNode rules) {
        if (!rules.isArray() || rules.isEmpty() || rules.size() > 50) throw ExecutionPlan.invalid("Provide one to 50 validation rules.");
        var data = input.isArray() ? rows(input) : List.of(input);
        var result = JSON.objectNode();
        var errors = result.putArray("errors");
        for (int index = 0; index < data.size(); index++) {
            var record = data.get(index);
            for (var rule : rules) {
                var field = rule.path("field").asText();
                var type = rule.path("type").asText("ANY");
                if (field.isBlank() || !List.of("ANY", "STRING", "INTEGER", "DECIMAL", "BOOLEAN", "EMAIL", "DATE",
                        "OBJECT", "ARRAY").contains(type)) throw ExecutionPlan.invalid("Invalid validation rule.");
                var value = lookup(record, field);
                if (matchesRule(value, rule, type)) continue;
                errors.addObject().put("row", index).put("field", field).put("message", "Value does not satisfy the configured rule.");
                if (errors.size() == 100) {
                    result.put("errorsTruncated", true);
                    return result.put("valid", false);
                }
            }
        }
        result.set("data", input);
        return bounded(result.put("valid", errors.isEmpty()));
    }

    private boolean matchesRule(JsonNode value, JsonNode rule, String type) {
        if (value.isMissingNode() || value.isNull()) return !rule.path("required").asBoolean();
        var text = value.asText();
        boolean valid = switch (type) {
            case "STRING" -> value.isTextual();
            case "INTEGER" -> value.isIntegralNumber();
            case "DECIMAL" -> value.isNumber();
            case "BOOLEAN" -> value.isBoolean();
            case "EMAIL" -> value.isTextual() && text.length() <= 254 && email(text);
            case "DATE" -> value.isTextual() && date(text);
            case "OBJECT" -> value.isObject();
            case "ARRAY" -> value.isArray();
            default -> true;
        };
        if (!valid) return false;
        if (value.isTextual() && (text.length() < rule.path("minLength").asInt(0)
                || text.length() > rule.path("maxLength").asInt(MAX_DATA))) return false;
        var minimum = rule.path("minimum");
        var maximum = rule.path("maximum");
        if (value.isNumber()) {
            var number = value.decimalValue();
            if (minimum.isNumber() && number.compareTo(minimum.decimalValue()) < 0) return false;
            if (maximum.isNumber() && number.compareTo(maximum.decimalValue()) > 0) return false;
        }
        return true;
    }

    private boolean email(String value) {
        try {
            var address = new jakarta.mail.internet.InternetAddress(value, true);
            address.validate();
            return address.getPersonal() == null && !address.isGroup() && address.getAddress().equals(value);
        } catch (jakarta.mail.internet.AddressException malformed) {
            return false;
        }
    }

    private boolean date(String value) {
        try {
            java.time.LocalDate.parse(value);
            return true;
        } catch (java.time.format.DateTimeParseException malformed) {
            return false;
        }
    }

    JsonNode field(JsonNode row, String path) {
        var value = lookup(row, path);
        if (value.isMissingNode()) throw ExecutionPlan.invalid("A configured dataset field is missing.");
        return value;
    }

    private JsonNode lookup(JsonNode row, String path) {
        if (path.isBlank()) return row;
        var value = row;
        for (var name : path.split("\\.", -1)) {
            if (name.isEmpty()) throw ExecutionPlan.invalid("Invalid field path.");
            value = value.path(name);
        }
        return value;
    }

    List<JsonNode> rows(JsonNode input) {
        if (!input.isArray() || input.size() > MAX_ROWS) throw ExecutionPlan.invalid("Expected a dataset of up to 1,000 records.");
        var rows = new ArrayList<JsonNode>();
        input.forEach(rows::add);
        return rows;
    }

    JsonNode bounded(JsonNode output) {
        if (output.toString().length() > MAX_DATA) throw ExecutionPlan.invalid("Transformation output exceeds its size limit.");
        return output;
    }

    char delimiter(JsonNode config) {
        var value = config.path("delimiter").asText(",");
        if (value.length() != 1 || ",;|\t".indexOf(value.charAt(0)) < 0) {
            throw ExecutionPlan.invalid("Use a comma, semicolon, pipe or tab as CSV delimiter.");
        }
        return value.charAt(0);
    }
}
