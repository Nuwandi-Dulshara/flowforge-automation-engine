package com.flowforge.execution.lua;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.flowforge.common.ApiFailure;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import static org.junit.jupiter.api.Assertions.*;

@EnabledIfEnvironmentVariable(named = "FLOWFORGE_EXECUTION_LUA_IMAGE", matches = ".+")
class IsolatedLuaAcceptanceTest {
    private final ObjectMapper json = new ObjectMapper();
    private final IsolatedLua lua = new IsolatedLua(json, System.getenv("FLOWFORGE_EXECUTION_LUA_IMAGE"));

    @Test
    void validatesAndExecutesJsonWithUnavailableOperatingSystemLibraries() throws Exception {
        var script = """
                function execute(input, variables)
                    assert(os == nil and io == nil and debug == nil and package == nil)
                    assert(require == nil and dofile == nil and loadfile == nil and luajava == nil)
                    return { total = input.amount + variables.tax, items = { "one", "two" } }
                end
                """;
        assertEquals("VALID", lua.run(script, null, null, true).path("status").asText());
        var output = lua.run(script, json.readTree("{\"amount\":12}"), json.readTree("{\"tax\":3}"), false)
                .path("output");
        assertEquals(15, output.path("total").asInt());
        assertEquals("two", output.path("items").get(1).asText());
    }

    @Test
    void rejectsInvalidSyntaxAndOversizedOutput() {
        assertEquals("LUA_SCRIPT_FAILED", assertThrows(ApiFailure.class,
                () -> lua.run("function execute(", null, null, true)).code());
        assertEquals("LUA_SCRIPT_FAILED", assertThrows(ApiFailure.class,
                () -> lua.run("function execute() return string.rep('x', 40000) end", null, null, false)).code());
    }

    @Test
    void terminatesAWorkerThatExceedsTheTimeLimit() {
        assertEquals("LUA_TIMEOUT", assertThrows(ApiFailure.class,
                () -> lua.run("function execute() while true do end end", null, null, false)).code());
    }
}
