package com.flowforge.execution;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.Locale;

final class ScalarTransforms {
    private static final JsonNodeFactory JSON = JsonNodeFactory.instance;

    static JsonNode string(JsonNode value, JsonNode config) {
        var operation = config.path("operation").asText();
        var source = text(value);
        var argument = config.path("argument").asText();
        if (source.length() > 32_768 || argument.length() > 200) throw ExecutionPlan.invalid("String input exceeds its size limit.");
        return switch (operation) {
            case "UPPERCASE" -> JSON.textNode(source.toUpperCase(Locale.ROOT));
            case "LOWERCASE" -> JSON.textNode(source.toLowerCase(Locale.ROOT));
            case "TRIM" -> JSON.textNode(source.strip());
            case "PREFIX" -> JSON.textNode(argument + source);
            case "SUFFIX" -> JSON.textNode(source + argument);
            case "LENGTH" -> JSON.numberNode(source.codePointCount(0, source.length()));
            case "REMOVE_WHITESPACE" -> JSON.textNode(source.replaceAll("\\s+", ""));
            case "REPLACE" -> {
                var replacement = config.path("replacement").asText();
                if (argument.isEmpty() || replacement.length() > 200
                        || (long) source.length() * Math.max(1, replacement.length()) > 65_536) {
                    throw ExecutionPlan.invalid("Invalid or oversized string replacement.");
                }
                yield JSON.textNode(source.replace(argument, replacement));
            }
            case "SUBSTRING" -> {
                var start = config.path("start").asInt(-1);
                var end = config.path("end").asInt(source.length());
                if (start < 0 || end < start || end > source.length()) throw ExecutionPlan.invalid("Invalid substring range.");
                yield JSON.textNode(source.substring(start, end));
            }
            case "SPLIT" -> {
                if (argument.isEmpty()) throw ExecutionPlan.invalid("Choose a split delimiter.");
                var parts = source.split(java.util.regex.Pattern.quote(argument), -1);
                if (parts.length > 1_000) throw ExecutionPlan.invalid("String split produces too many values.");
                var output = JSON.arrayNode();
                for (var part : parts) output.add(part);
                yield output;
            }
            default -> throw ExecutionPlan.invalid("Unsupported string operation.");
        };
    }

    static JsonNode math(JsonNode value, JsonNode operand, JsonNode config) {
        var left = number(value);
        var operation = config.path("operation").asText();
        var right = switch (operation) {
            case "ROUND", "ABS" -> BigDecimal.ZERO;
            default -> number(operand);
        };
        try {
            var result = switch (operation) {
                case "ADD" -> left.add(right, MathContext.DECIMAL128);
                case "SUBTRACT" -> left.subtract(right, MathContext.DECIMAL128);
                case "MULTIPLY" -> left.multiply(right, MathContext.DECIMAL128);
                case "DIVIDE" -> left.divide(right, MathContext.DECIMAL128);
                case "PERCENTAGE" -> left.multiply(right, MathContext.DECIMAL128).movePointLeft(2);
                case "MODULO" -> left.remainder(right, MathContext.DECIMAL128);
                case "MIN" -> left.min(right);
                case "MAX" -> left.max(right);
                case "ABS" -> left.abs(MathContext.DECIMAL128);
                case "ROUND" -> {
                    var precision = config.path("precision").asInt(2);
                    if (precision < 0 || precision > 18) throw ExecutionPlan.invalid("Precision must be between zero and 18.");
                    yield left.setScale(precision, RoundingMode.valueOf(config.path("roundingMode").asText("HALF_UP")));
                }
                default -> throw ExecutionPlan.invalid("Unsupported mathematical operation.");
            };
            return JSON.numberNode(result);
        } catch (ArithmeticException | IllegalArgumentException invalid) {
            throw ExecutionPlan.invalid("The mathematical operation could not be performed.");
        }
    }

    static JsonNode date(JsonNode value, JsonNode operand, JsonNode config) {
        var operation = config.path("operation").asText();
        if ("NOW".equals(operation)) return JSON.textNode(Instant.now().toString());
        try {
            var zone = ZoneId.of(config.path("timezone").asText("UTC"));
            var date = parseDate(text(value), zone, config.path("inputFormat").asText("ISO_INSTANT"));
            return switch (operation) {
                case "PARSE", "CONVERT_TIME_ZONE" -> JSON.textNode(date.toOffsetDateTime().toString());
                case "FORMAT" -> {
                    var pattern = config.path("outputFormat").asText("uuuu-MM-dd HH:mm:ss");
                    if (pattern.length() > 80) throw ExecutionPlan.invalid("Invalid date output format.");
                    yield JSON.textNode(date.format(DateTimeFormatter.ofPattern(pattern, Locale.ROOT)));
                }
                case "ADD_DAYS" -> JSON.textNode(date.plusDays(number(operand).longValueExact()).toOffsetDateTime().toString());
                case "SUBTRACT_DAYS" -> JSON.textNode(date.minusDays(number(operand).longValueExact()).toOffsetDateTime().toString());
                case "ADD_HOURS" -> JSON.textNode(date.plusHours(number(operand).longValueExact()).toOffsetDateTime().toString());
                case "SUBTRACT_HOURS" -> JSON.textNode(date.minusHours(number(operand).longValueExact()).toOffsetDateTime().toString());
                case "DIFFERENCE_DAYS" -> JSON.numberNode(ChronoUnit.DAYS.between(date, parseDate(text(operand), zone,
                        config.path("inputFormat").asText("ISO_INSTANT"))));
                case "YEAR" -> JSON.numberNode(date.getYear());
                case "MONTH" -> JSON.numberNode(date.getMonthValue());
                case "DAY" -> JSON.numberNode(date.getDayOfMonth());
                case "WEEKDAY" -> JSON.textNode(date.getDayOfWeek().name());
                default -> throw ExecutionPlan.invalid("Unsupported date operation.");
            };
        } catch (java.time.DateTimeException | IllegalArgumentException | ArithmeticException invalid) {
            throw ExecutionPlan.invalid("Invalid date, time zone or numeric offset.");
        }
    }

    static JsonNode convert(JsonNode value, JsonNode config, DataTransforms transforms) {
        if (value.isNull()) return config.has("defaultValue") ? config.path("defaultValue") : value;
        try {
            return switch (config.path("targetType").asText()) {
                case "STRING" -> JSON.textNode(value.isContainerNode() ? value.toString() : value.asText());
                case "INTEGER" -> JSON.numberNode(number(value).intValueExact());
                case "LONG" -> JSON.numberNode(number(value).longValueExact());
                case "DECIMAL" -> JSON.numberNode(number(value));
                case "BOOLEAN" -> {
                    var text = text(value);
                    if (!"true".equalsIgnoreCase(text) && !"false".equalsIgnoreCase(text)) {
                        throw ExecutionPlan.invalid("Boolean conversion requires 'true' or 'false'.");
                    }
                    yield JSON.booleanNode(Boolean.parseBoolean(text));
                }
                case "DATE" -> JSON.textNode(LocalDate.parse(text(value)).toString());
                case "DATETIME" -> JSON.textNode(Instant.parse(text(value)).toString());
                case "OBJECT" -> convertedJson(value, transforms, true);
                case "ARRAY" -> convertedJson(value, transforms, false);
                default -> throw ExecutionPlan.invalid("Unsupported conversion type.");
            };
        } catch (RuntimeException invalid) {
            if (!config.path("strict").asBoolean(true) && config.has("defaultValue")) return config.path("defaultValue");
            throw ExecutionPlan.invalid("Cannot convert the value to the configured type.");
        }
    }

    private static JsonNode convertedJson(JsonNode value, DataTransforms transforms, boolean object) {
        var parsed = transforms.parseJson(value);
        if (object ? !parsed.isObject() : !parsed.isArray()) throw ExecutionPlan.invalid("Converted JSON has the wrong shape.");
        return parsed;
    }

    private static ZonedDateTime parseDate(String text, ZoneId zone, String format) {
        if (text.length() > 128) throw ExecutionPlan.invalid("Invalid date input length.");
        return switch (format) {
            case "ISO_INSTANT" -> Instant.parse(text).atZone(zone);
            case "ISO_LOCAL_DATE" -> LocalDate.parse(text).atStartOfDay(zone);
            case "ISO_OFFSET_DATE_TIME" -> java.time.OffsetDateTime.parse(text).atZoneSameInstant(zone);
            default -> throw ExecutionPlan.invalid("Choose a supported ISO date input format.");
        };
    }

    private static BigDecimal number(JsonNode value) {
        var text = text(value);
        if (text.length() > 128) throw ExecutionPlan.invalid("Numeric value exceeds its size limit.");
        try {
            var number = new BigDecimal(text);
            if (Math.abs((long) number.scale()) > 1_000) throw ExecutionPlan.invalid("Numeric exponent exceeds its limit.");
            return number;
        } catch (NumberFormatException invalid) {
            throw ExecutionPlan.invalid("Expected a decimal number.");
        }
    }

    private static String text(JsonNode value) {
        if (value.isMissingNode() || !value.isValueNode() || value.isNull()) throw ExecutionPlan.invalid("Expected a scalar value.");
        return value.asText();
    }
}
