package com.flowforge.execution.lua;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.flowforge.common.ApiFailure;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

@Component
public class IsolatedLua {
    private static final Set<String> DOCKER_ENVIRONMENT = Set.of(
            "PATH", "SYSTEMROOT", "WINDIR", "USERPROFILE", "HOME", "DOCKER_CONFIG", "DOCKER_CONTEXT",
            "TEMP", "TMP", "XDG_RUNTIME_DIR");
    private static final int MAX_RESPONSE = 65_536;
    private final Semaphore slots = new Semaphore(2);
    private final ObjectMapper json;
    private final String image;

    public IsolatedLua(ObjectMapper json, @Value("${flowforge.execution.lua-image:}") String image) {
        this.json = json;
        this.image = image.strip();
        if (!this.image.isEmpty() && !this.image.matches("[a-z0-9][A-Za-z0-9./:_@-]{0,199}")) {
            throw new IllegalArgumentException("Invalid Lua worker image reference.");
        }
    }

    public JsonNode run(String source, JsonNode input, JsonNode variables, boolean validate) {
        return run(source, input, variables, validate, () -> true);
    }

    public boolean enabled() {
        return !image.isEmpty();
    }

    public JsonNode run(String source, JsonNode input, JsonNode variables, boolean validate, BooleanSupplier active) {
        if (image.isEmpty()) throw failure(HttpStatus.SERVICE_UNAVAILABLE, "LUA_DISABLED", "Isolated Lua is not configured.");
        if (source == null || source.isBlank() || source.getBytes(StandardCharsets.UTF_8).length > 65_536) {
            throw failure(HttpStatus.BAD_REQUEST, "LUA_SOURCE", "Provide Lua source of at most 65,536 bytes.");
        }
        if (!slots.tryAcquire()) throw failure(HttpStatus.TOO_MANY_REQUESTS, "LUA_BUSY", "Lua workers are busy.");
        var container = "flowforge-lua-" + UUID.randomUUID();
        Process process = null;
        try {
            process = docker(List.of("run", "--pull", "never", "--rm", "--name", container,
                    "--network", "none", "--read-only", "--memory", "128m", "--memory-swap", "128m",
                    "--cpus", "0.5", "--pids-limit", "48", "--cap-drop", "ALL", "--security-opt",
                    "no-new-privileges", "--user", "65532:65532", "--interactive", image)).start();
            var child = process;
            var body = json.createObjectNode().put("source", source).put("validate", validate);
            body.set("input", input == null ? json.createObjectNode() : input);
            body.set("variables", variables == null ? json.createObjectNode() : variables);
            var bytes = json.writeValueAsBytes(body);
            if (bytes.length > 128 * 1024) throw failure(HttpStatus.BAD_REQUEST, "LUA_PAYLOAD", "Lua input is too large.");
            var writer = new FutureTask<Void>(() -> {
                try (var stdin = child.getOutputStream()) {
                    stdin.write(bytes);
                }
                return null;
            });
            var started = new AtomicLong();
            var reader = new FutureTask<>(() -> {
                try (var stdout = child.getInputStream()) {
                    var marker = new String(stdout.readNBytes(6), StandardCharsets.US_ASCII);
                    if (!"READY\n".equals(marker)) throw new IOException("Missing Lua worker startup signal");
                    started.set(System.nanoTime());
                    return stdout.readNBytes(MAX_RESPONSE + 1);
                }
            });
            Thread.startVirtualThread(writer);
            Thread.startVirtualThread(reader);
            var startupDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(25);
            while (!process.waitFor(250, TimeUnit.MILLISECONDS)) {
                if (!active.getAsBoolean()) {
                    throw failure(HttpStatus.CONFLICT, "LUA_CANCELLED", "The Lua invocation was cancelled.");
                }
                var now = System.nanoTime();
                var start = started.get();
                if (start == 0 && now >= startupDeadline) {
                    throw failure(HttpStatus.SERVICE_UNAVAILABLE, "LUA_UNAVAILABLE", "The Lua worker did not start in time.");
                }
                if (start != 0 && now - start >= TimeUnit.SECONDS.toNanos(8)) {
                    throw failure(HttpStatus.REQUEST_TIMEOUT, "LUA_TIMEOUT", "The Lua worker exceeded its time limit.");
                }
            }
            var output = reader.get(1, TimeUnit.SECONDS);
            if (process.exitValue() != 0 || output.length == 0 || output.length > MAX_RESPONSE) {
                throw failure(HttpStatus.UNPROCESSABLE_ENTITY, "LUA_WORKER_FAILED",
                        "The Lua worker could not complete within its execution limits.");
            }
            writer.get(1, TimeUnit.SECONDS);
            var response = json.readTree(output);
            if (response == null || !List.of("VALID", "SUCCESS").contains(response.path("status").asText())) {
                throw failure(HttpStatus.UNPROCESSABLE_ENTITY, "LUA_SCRIPT_FAILED", "Lua could not process this script.");
            }
            return response;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw failure(HttpStatus.SERVICE_UNAVAILABLE, "LUA_INTERRUPTED", "The Lua worker was interrupted.");
        } catch (IOException | ExecutionException | TimeoutException unavailable) {
            throw failure(HttpStatus.SERVICE_UNAVAILABLE, "LUA_UNAVAILABLE", "The isolated Lua worker is unavailable.");
        } finally {
            if (process != null && process.isAlive()) {
                process.destroyForcibly();
                remove(container);
            }
            slots.release();
        }
    }

    private ProcessBuilder docker(List<String> args) {
        var command = new java.util.ArrayList<>(List.of("docker"));
        command.addAll(args);
        var process = new ProcessBuilder(command).redirectError(ProcessBuilder.Redirect.DISCARD);
        process.environment().keySet().removeIf(key -> !DOCKER_ENVIRONMENT.contains(key.toUpperCase(Locale.ROOT)));
        return process;
    }

    private void remove(String container) {
        try {
            var cleanup = docker(List.of("rm", "--force", container))
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
            if (!cleanup.waitFor(2, TimeUnit.SECONDS)) cleanup.destroyForcibly();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        } catch (IOException unavailable) {
            // The container is also configured for automatic removal when it exits.
        }
    }

    private ApiFailure failure(HttpStatus status, String code, String message) {
        return new ApiFailure(status, code, message);
    }
}
