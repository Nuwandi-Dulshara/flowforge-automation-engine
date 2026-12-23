package com.flowforge.builder;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

@Component
public class NodeCatalogue {
    public record Field(String key, String kind, boolean required) {}
    public record Type(String type, String category, String name, String description, String color,
                       List<String> inputs, List<String> outputs, List<Field> fields, String availability) {}

    private final List<Type> types;
    private final Map<String, Type> byId;

    public NodeCatalogue(ObjectMapper mapper) throws IOException {
        try (var source = new ClassPathResource("builder/node-types.json").getInputStream()) {
            types = List.copyOf(mapper.readValue(source, new TypeReference<List<Type>>() {}));
        }
        byId = types.stream().collect(Collectors.toUnmodifiableMap(Type::type, Function.identity()));
    }

    public List<Type> types() { return types; }

    public Type find(String type) { return byId.get(type); }

    public List<String> outputs(Type type, JsonNode config) {
        if (!"SWITCH".equals(type.type()) || !config.path("cases").isArray()) return type.outputs();
        var ports = new ArrayList<>(type.outputs());
        for (int index = 0; index < config.path("cases").size(); index++) ports.add("case-" + index);
        return ports;
    }
}

