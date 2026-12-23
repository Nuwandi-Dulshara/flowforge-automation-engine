package com.flowforge.integration;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class IntegrationHttpTest {
    @Test
    void sendsRealHttpRequestsAndSanitizesResponses() throws Exception {
        var json = new ObjectMapper();
        var credentials = mock(IntegrationCredentials.class);
        var connections = mock(IntegrationConnections.class);
        when(connections.prepare(any(), any(), any())).thenAnswer(invocation ->
                new IntegrationConnections.Prepared(null, 0, invocation.getArgument(2)));
        var environment = new MockEnvironment();
        environment.setActiveProfiles("test");
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/orders", exchange -> {
            try (exchange) {
                var body = exchange.getRequestBody().readAllBytes();
                var result = ("PATCH:" + exchange.getRequestURI().getRawQuery() + ":" + new String(body, StandardCharsets.UTF_8));
                var output = json.createObjectNode().put("received", result).put("token", "redact-me");
                byte[] response = json.writeValueAsBytes(output);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.getResponseHeaders().set("Set-Cookie", "session=not-for-workflows");
                exchange.sendResponseHeaders(exchange.getRequestMethod().equals("PATCH") ? 201 : 400, response.length);
                exchange.getResponseBody().write(response);
            }
        });
        server.createContext("/redirect", exchange -> {
            try (exchange) {
                exchange.getResponseHeaders().set("Location", "/target");
                exchange.sendResponseHeaders(302, -1);
            }
        });
        server.createContext("/target", exchange -> {
            try (exchange) {
                exchange.sendResponseHeaders(204, -1);
            }
        });
        server.start();
        try {
            var http = new IntegrationHttp(json, credentials, connections, new OutboundDns(environment, "127.0.0.1"));
            try {
                var request = json.createObjectNode().put("method", "PATCH")
                        .put("url", "http://127.0.0.1:" + server.getAddress().getPort() + "/orders");
                request.putObject("query").put("source", "flow forge");
                request.putObject("jsonBody").put("amount", 3);
                var response = http.execute(UUID.randomUUID(), UUID.randomUUID(), request, () -> true);
                assertEquals(201, response.path("statusCode").asInt());
                assertEquals("PATCH:source=flow%20forge:{\"amount\":3}", response.path("body").path("received").asText());
                assertEquals("[Redacted]", response.path("body").path("token").asText());
                assertFalse(response.path("headers").has("set-cookie"));
                var redirect = json.createObjectNode().put("method", "GET")
                        .put("url", "http://127.0.0.1:" + server.getAddress().getPort() + "/redirect");
                assertEquals(302, http.execute(UUID.randomUUID(), UUID.randomUUID(), redirect, () -> true).path("statusCode").asInt());
                redirect.put("followRedirects", true);
                assertEquals(204, http.execute(UUID.randomUUID(), UUID.randomUUID(), redirect, () -> true).path("statusCode").asInt());
            } finally {
                http.close();
            }
        } finally {
            server.stop(0);
        }
    }
}
