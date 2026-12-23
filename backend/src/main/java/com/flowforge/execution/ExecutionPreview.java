package com.flowforge.execution;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
class ExecutionPreview {
    private static final JsonNodeFactory JSON = JsonNodeFactory.instance;
    private static final Pattern TOKEN = Pattern.compile(
            "(?i)(?:bearer\\s+\\S+|-----BEGIN [A-Z ]*PRIVATE KEY-----|\\beyJ[A-Za-z0-9_-]{8,}\\.[A-Za-z0-9_-]{8,}\\.[A-Za-z0-9_-]{8,}"
                    + "|\\b(?:password|token|api[ _-]?key|secret|authorization)\\s*[:=]\\s*\\S+)");
    private final Set<String> keys;

    ExecutionPreview(@Value("${flowforge.execution.redact-fields:}") String additional) {
        var names = new HashSet<>(Set.of("password", "token", "accesstoken", "refreshtoken", "authorization",
                "apikey", "secret", "clientsecret", "connectionstring", "credential", "credentials", "cookie",
                "setcookie", "privatekey"));
        Arrays.stream(additional.split(",")).map(this::normalise).filter(name -> !name.isEmpty()).forEach(names::add);
        keys = Set.copyOf(names);
    }

    record Preview(JsonNode value, boolean truncated) {}

    Preview render(JsonNode input) {
        var budget = new Budget();
        var value = copy(input, budget, 0);
        if (value.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8).length > 16_384) {
            return new Preview(JSON.textNode("[Truncated]"), true);
        }
        return new Preview(value, budget.truncated);
    }

    private JsonNode copy(JsonNode source, Budget budget, int depth) {
        if (depth > 8 || !budget.spend(12)) return budget.omit();
        if (source.isObject()) {
            var object = JSON.objectNode();
            for (var entry : source.properties()) {
                if (!budget.spend(entry.getKey().length())) break;
                object.set(entry.getKey(), sensitive(entry.getKey()) ? JSON.textNode("[Redacted]")
                        : copy(entry.getValue(), budget, depth + 1));
            }
            return object;
        }
        if (source.isArray()) {
            var array = JSON.arrayNode();
            for (var child : source) {
                if (budget.remaining <= 0) {
                    budget.truncated = true;
                    break;
                }
                array.add(copy(child, budget, depth + 1));
            }
            return array;
        }
        if (source.isTextual() && TOKEN.matcher(source.textValue()).find()) return JSON.textNode("[Redacted]");
        if (!budget.spend(source.asText().length())) return budget.omit();
        return source;
    }

    private boolean sensitive(String key) {
        return keys.contains(normalise(key));
    }

    private String normalise(String key) {
        return key.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
    }

    private static final class Budget {
        private int remaining = 8192;
        private boolean truncated;

        private boolean spend(int length) {
            remaining -= length;
            if (remaining < 0) truncated = true;
            return remaining >= 0;
        }

        private JsonNode omit() {
            truncated = true;
            return JSON.textNode("[Truncated]");
        }
    }
}
