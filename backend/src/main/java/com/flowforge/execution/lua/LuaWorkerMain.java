package com.flowforge.execution.lua;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import org.luaj.vm2.Globals;
import org.luaj.vm2.LuaTable;
import org.luaj.vm2.LuaValue;
import org.luaj.vm2.compiler.LuaC;
import org.luaj.vm2.lib.BaseLib;
import org.luaj.vm2.lib.MathLib;
import org.luaj.vm2.lib.PackageLib;
import org.luaj.vm2.lib.StringLib;
import org.luaj.vm2.lib.TableLib;

public final class LuaWorkerMain {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final JsonNodeFactory VALUES = JsonNodeFactory.instance;

    private LuaWorkerMain() {}

    public static void main(String[] args) throws Exception {
        System.out.write("READY\n".getBytes(StandardCharsets.US_ASCII));
        System.out.flush();
        var requestBytes = System.in.readNBytes(128 * 1024 + 1);
        var response = VALUES.objectNode();
        try {
            if (requestBytes.length > 128 * 1024) throw new IllegalArgumentException();
            var request = JSON.readTree(new String(requestBytes, StandardCharsets.UTF_8));
            var source = request.path("source").textValue();
            if (source == null || source.getBytes(StandardCharsets.UTF_8).length > 65_536) {
                throw new IllegalArgumentException();
            }
            var globals = globals();
            var chunk = globals.load(new java.io.ByteArrayInputStream(source.getBytes(StandardCharsets.UTF_8)),
                    "workflow", "t", globals);
            if (request.path("validate").asBoolean()) {
                response.put("status", "VALID");
            } else {
                chunk.call();
                var execute = globals.get("execute");
                if (!execute.isfunction()) throw new IllegalArgumentException();
                var result = execute.call(toLua(request.path("input"), 0), toLua(request.path("variables"), 0));
                var value = toJson(result, Collections.newSetFromMap(new IdentityHashMap<>()), new int[]{0}, 0);
                if (JSON.writeValueAsBytes(value).length > 32_768) throw new IllegalArgumentException();
                response.put("status", "SUCCESS").set("output", value);
            }
        } catch (RuntimeException failure) {
            response.removeAll().put("status", "FAILED");
        }
        JSON.writeValue(System.out, response);
    }

    private static Globals globals() {
        var globals = new Globals();
        globals.load(new BaseLib());
        globals.load(new PackageLib());
        globals.load(new TableLib());
        globals.load(new StringLib());
        globals.load(new MathLib());
        LuaC.install(globals);
        for (String unsafe : List.of("dofile", "loadfile", "load", "loadstring", "module", "package",
                "require", "collectgarbage", "print")) {
            globals.set(unsafe, LuaValue.NIL);
        }
        globals.get("string").set("dump", LuaValue.NIL);
        return globals;
    }

    private static LuaValue toLua(JsonNode value, int depth) {
        if (depth > 24) throw new IllegalArgumentException();
        if (value.isNull() || value.isMissingNode()) return LuaValue.NIL;
        if (value.isBoolean()) return LuaValue.valueOf(value.booleanValue());
        if (value.isNumber()) {
            var number = value.doubleValue();
            if (!Double.isFinite(number)) throw new IllegalArgumentException();
            return LuaValue.valueOf(number);
        }
        if (value.isTextual()) return LuaValue.valueOf(value.textValue());
        var table = new LuaTable();
        if (value.isArray()) {
            for (int index = 0; index < value.size(); index++) table.set(index + 1, toLua(value.get(index), depth + 1));
        } else {
            for (var property : value.properties()) table.set(property.getKey(), toLua(property.getValue(), depth + 1));
        }
        return table;
    }

    private static JsonNode toJson(LuaValue value, Set<LuaValue> stack, int[] elements, int depth) {
        if (depth > 24 || ++elements[0] > 4096) throw new IllegalArgumentException();
        return switch (value.type()) {
            case LuaValue.TNIL -> VALUES.nullNode();
            case LuaValue.TBOOLEAN -> VALUES.booleanNode(value.toboolean());
            case LuaValue.TNUMBER -> {
                var number = value.todouble();
                if (!Double.isFinite(number)) throw new IllegalArgumentException();
                yield VALUES.numberNode(number);
            }
            case LuaValue.TSTRING -> {
                var text = value.tojstring();
                if (text.length() > 32_768) throw new IllegalArgumentException();
                yield VALUES.textNode(text);
            }
            case LuaValue.TTABLE -> table(value, stack, elements, depth);
            default -> throw new IllegalArgumentException();
        };
    }

    private static JsonNode table(LuaValue value, Set<LuaValue> stack, int[] elements, int depth) {
        if (!stack.add(value)) throw new IllegalArgumentException();
        var object = VALUES.objectNode();
        var array = VALUES.arrayNode();
        var table = value.checktable();
        var keys = table.keys();
        if (keys.length > 4096) throw new IllegalArgumentException();
        if (keys.length != 0 && java.util.Arrays.stream(keys)
                .allMatch(key -> key.type() == LuaValue.TNUMBER && key.isint()
                        && key.toint() >= 1 && key.toint() <= keys.length)) {
            for (int index = 1; index <= keys.length; index++) {
                array.add(toJson(table.rawget(index), stack, elements, depth + 1));
            }
            stack.remove(value);
            return array;
        }
        for (var key : keys) {
            if (key.type() != LuaValue.TSTRING || key.tojstring().length() > 1024) throw new IllegalArgumentException();
            object.set(key.tojstring(), toJson(table.rawget(key), stack, elements, depth + 1));
        }
        stack.remove(value);
        return object;
    }
}
