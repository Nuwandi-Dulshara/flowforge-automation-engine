package com.flowforge.integration;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.flowforge.common.ApiFailure;
import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.net.URI;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import org.apache.hc.client5.http.classic.methods.HttpUriRequestBase;
import org.apache.hc.client5.http.config.ConnectionConfig;
import org.apache.hc.client5.http.config.RequestConfig;
import org.apache.hc.client5.http.impl.DefaultRedirectStrategy;
import org.apache.hc.client5.http.impl.classic.CloseableHttpClient;
import org.apache.hc.client5.http.impl.classic.HttpClients;
import org.apache.hc.client5.http.impl.io.PoolingHttpClientConnectionManagerBuilder;
import org.apache.hc.client5.http.entity.mime.MultipartEntityBuilder;
import org.apache.hc.core5.http.HttpEntity;
import org.apache.hc.core5.http.HttpException;
import org.apache.hc.core5.http.HttpHost;
import org.apache.hc.core5.http.HttpRequest;
import org.apache.hc.core5.http.HttpResponse;
import org.apache.hc.core5.http.protocol.HttpContext;
import org.apache.hc.core5.http.ContentType;
import org.apache.hc.core5.http.io.entity.ByteArrayEntity;
import org.apache.hc.core5.net.URIBuilder;
import org.apache.hc.core5.util.Timeout;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

@Service
public class IntegrationHttp {
    private static final int LIMIT = 64 * 1024;
    private static final Set<String> METHODS = Set.of("GET", "POST", "PUT", "PATCH", "DELETE", "HEAD", "OPTIONS");
    private static final Set<String> BLOCKED_HEADERS = Set.of("host", "authorization", "proxy-authorization", "cookie",
            "connection", "proxy-connection", "content-length", "transfer-encoding", "te", "trailer", "upgrade",
             "expect", "forwarded", "x-forwarded-for", "x-forwarded-host", "x-forwarded-proto", "content-type",
            "x-flowforge-timestamp", "x-flowforge-signature", "x-event-id");
    private static final Set<String> RESPONSE_HEADERS = Set.of("content-type", "content-length", "retry-after");

    private final ObjectMapper json;
    private final IntegrationCredentials credentials;
    private final IntegrationConnections connections;
    private final OutboundDns dns;
    private final CloseableHttpClient client;
    private final Semaphore slots = new Semaphore(8);
    private final java.util.concurrent.ScheduledThreadPoolExecutor cancellation =
            new java.util.concurrent.ScheduledThreadPoolExecutor(2, Thread.ofPlatform().daemon().factory());

    IntegrationHttp(ObjectMapper json, IntegrationCredentials credentials, IntegrationConnections connections, OutboundDns dns) {
        this.json = json;
        this.credentials = credentials;
        this.connections = connections;
        this.dns = dns;
        cancellation.setRemoveOnCancelPolicy(true);
        var pool = PoolingHttpClientConnectionManagerBuilder.create().setDnsResolver(dns)
                .setMaxConnTotal(8).setMaxConnPerRoute(4)
                .setDefaultConnectionConfig(ConnectionConfig.custom().setConnectTimeout(Timeout.ofSeconds(5)).build())
                .build();
        client = HttpClients.custom().setConnectionManager(pool).disableAutomaticRetries().setRedirectStrategy(new SameOriginRedirects())
                .disableCookieManagement().disableContentCompression().disableAuthCaching()
                .evictIdleConnections(org.apache.hc.core5.util.TimeValue.ofSeconds(30)).build();
    }

    @PreDestroy
    void close() throws IOException {
        cancellation.shutdownNow();
        client.close();
    }

    public JsonNode execute(UUID workspace, UUID actor, JsonNode config, BooleanSupplier active) {
        if (!config.isObject()) throw invalid();
        if (!slots.tryAcquire()) throw failure("HTTP_TRANSIENT", "Outbound HTTP is busy.");
        try {
            var configured = (com.fasterxml.jackson.databind.node.ObjectNode) config.deepCopy();
            configured.put("url", pathParameters(config.path("url").asText(), config.path("pathParameters")));
            var connection = connections.prepare(workspace, actor, configured);
            var started = System.nanoTime();
            JsonNode result;
            try {
                result = send(workspace, actor, connection.configuration(), active);
            } catch (ApiFailure failure) {
                if (!"HTTP_CANCELLED".equals(failure.code())) connections.record(workspace, connection, false,
                        failure instanceof HttpTransientFailure upstream ? upstream.upstreamStatus() : null, failure.code(),
                        TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started));
                throw failure;
            }
            connections.record(workspace, connection, result.path("successful").asBoolean(), result.path("statusCode").asInt(),
                    null, TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started));
            return result;
        } finally {
            slots.release();
        }
    }

    private JsonNode send(UUID workspace, UUID actor, JsonNode config, BooleanSupplier active) {
        var method = config.path("method").asText();
        var timeout = config.path("timeout").asInt(30);
        var responseType = config.path("responseType").asText("AUTO");
        if (!METHODS.contains(method) || timeout < 1 || timeout > 60
                || !Set.of("AUTO", "JSON", "TEXT").contains(responseType)) throw invalid();
        var destination = destination(config.path("url").asText());
        validateLiteral(destination);
        var builder = new URIBuilder(destination);
        for (var entry : objectProperties(config.path("query"))) {
            if (sensitive(entry.getKey())) throw invalid();
            builder.addParameter(entry.getKey(), scalar(entry.getValue()));
        }
        var request = new HttpUriRequestBase(method, URI.create(builder.toString()));
        var redirects = config.path("followRedirects").asBoolean() && Set.of("GET", "HEAD").contains(method);
        request.setConfig(RequestConfig.custom().setConnectionRequestTimeout(Timeout.ofSeconds(3))
                .setResponseTimeout(Timeout.ofSeconds(timeout)).setRedirectsEnabled(redirects).setMaxRedirects(3).build());
        for (var entry : objectProperties(config.path("headers"))) {
            var name = entry.getKey();
            if (BLOCKED_HEADERS.contains(name.toLowerCase(Locale.ROOT)) || sensitive(name)) throw invalid();
            request.setHeader(headerName(name), scalar(entry.getValue()));
        }
        var body = config.hasNonNull("jsonBody") ? config.path("jsonBody") : config.path("body");
        if (!body.isMissingNode() && !body.isNull()) {
            var type = config.path("contentType").asText(body.isTextual() ? "text/plain" : "application/json");
            request.setEntity(entity(type, body));
        }
        if (!active.getAsBoolean()) throw failure("HTTP_CANCELLED", "The request was cancelled.");
        var secrets = new ArrayList<>(authenticate(workspace, actor, config, destination, request));
        signWebhook(workspace, actor, config, destination, request, secrets);
        var started = System.nanoTime();
        var expired = new AtomicBoolean();
        if (!active.getAsBoolean()) throw failure("HTTP_CANCELLED", "The request was cancelled.");
        var watcher = cancellation.scheduleAtFixedRate(() -> {
            if (System.nanoTime() - started >= TimeUnit.SECONDS.toNanos(timeout)) {
                expired.set(true);
                request.cancel();
                return;
            }
            try {
                if (!active.getAsBoolean()) request.cancel();
            } catch (RuntimeException unavailable) {
                request.cancel();
            }
        }, 250, 250, TimeUnit.MILLISECONDS);
        try {
            return client.execute(request, response -> {
                int status = response.getCode();
                if (status == 408 || status == 429 || status >= 500) {
                    var retryAfter = response.getFirstHeader("Retry-After");
                    throw new HttpTransientFailure(status, retryAfter == null ? null : retryAfter.getValue());
                }
                var entity = response.getEntity();
                var bytes = entity == null ? new byte[0] : entity.getContent().readNBytes(LIMIT + 1);
                if (bytes.length > LIMIT) {
                    request.cancel();
                    throw failure("HTTP_RESPONSE_TOO_LARGE", "The upstream response exceeds the size limit.");
                }
                var headers = json.createObjectNode();
                for (var header : response.getHeaders()) {
                    var name = header.getName().toLowerCase(Locale.ROOT);
                    if (RESPONSE_HEADERS.contains(name)) headers.put(name, redact(header.getValue(), secrets));
                }
                var text = redact(new String(bytes, StandardCharsets.UTF_8), secrets);
                var result = json.createObjectNode().put("statusCode", status).put("successful", status >= 200 && status < 300)
                        .put("durationMs", TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started));
                result.set("headers", headers);
                boolean parseJson = "JSON".equals(responseType) || "AUTO".equals(responseType)
                        && headers.path("content-type").asText().toLowerCase(Locale.ROOT).contains("json");
                if (text.isBlank()) result.putNull("body");
                else if (parseJson && !"[Redacted]".equals(text)) {
                    try {
                        var parsed = json.reader().with(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                                .readTree(text);
                        result.set("body", scrub(parsed, secrets, 0));
                    } catch (IOException invalid) {
                        throw failure("HTTP_INVALID_RESPONSE", "The upstream response is not valid JSON.");
                    }
                } else result.put("body", text);
                return result;
            });
        } catch (UnknownHostException rejected) {
            throw failure("HTTP_DESTINATION_UNAVAILABLE", "The outbound destination is unavailable or prohibited.");
        } catch (IOException unavailable) {
            if (request.isCancelled() && !expired.get()) throw failure("HTTP_CANCELLED", "The request was cancelled.");
            throw failure("HTTP_TRANSIENT", "The upstream connection failed or timed out.");
        } finally {
            watcher.cancel(false);
        }
    }

    private String pathParameters(String template, JsonNode parameters) {
        if (template.length() > 4096) throw invalid();
        var matcher = java.util.regex.Pattern.compile("\\{([A-Za-z_][A-Za-z0-9_-]{0,63})}").matcher(template);
        var values = objectProperties(parameters);
        if (!matcher.find()) {
            if (!values.isEmpty()) throw invalid();
            return template;
        }
        // Parse with a neutral placeholder to locate the path independently of the authority and query.
        var neutral = matcher.replaceAll("FLOWFORGEPARAM");
        URI uri;
        try {
            uri = URI.create(neutral);
        } catch (IllegalArgumentException malformed) {
            throw invalid();
        }
        int count = neutral.split("FLOWFORGEPARAM", -1).length;
        if (uri.getRawPath() == null || uri.getRawPath().split("FLOWFORGEPARAM", -1).length != count) throw invalid();
        var resolved = new StringBuilder();
        matcher.reset();
        var used = new java.util.HashSet<String>();
        while (matcher.find()) {
            var key = matcher.group(1);
            var value = scalar(parameters.path(key));
            if (value.isBlank() || value.equals(".") || value.equals("..") || value.contains("/") || value.contains("\\")) {
                throw invalid();
            }
            used.add(key);
            var encoded = java.net.URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
            matcher.appendReplacement(resolved, java.util.regex.Matcher.quoteReplacement(encoded));
        }
        matcher.appendTail(resolved);
        if (used.size() != values.size() || resolved.length() > 4096) throw invalid();
        return resolved.toString();
    }

    private HttpEntity entity(String type, JsonNode body) {
        if (!Set.of("application/json", "text/plain", "application/xml", "text/xml",
                "application/x-www-form-urlencoded", "multipart/form-data").contains(type)) throw invalid();
        if ("multipart/form-data".equals(type)) {
            var multipart = MultipartEntityBuilder.create();
            for (var part : objectProperties(body)) {
                var name = part.getKey();
                if (!name.matches("[A-Za-z0-9_.-]{1,80}")) throw invalid();
                multipart.addTextBody(name, scalar(part.getValue()), ContentType.TEXT_PLAIN.withCharset(StandardCharsets.UTF_8));
            }
            var entity = multipart.build();
            if (entity.getContentLength() > LIMIT) throw invalid();
            return entity;
        }
        byte[] bytes;
        if ("application/x-www-form-urlencoded".equals(type)) {
            var form = new URIBuilder();
            for (var entry : objectProperties(body)) form.addParameter(entry.getKey(), scalar(entry.getValue()));
            var encoded = form.toString();
            bytes = (encoded.isEmpty() ? "" : encoded.substring(1)).getBytes(StandardCharsets.UTF_8);
        } else {
            bytes = (body.isTextual() ? body.textValue() : body.toString()).getBytes(StandardCharsets.UTF_8);
        }
        if (bytes.length > LIMIT) throw invalid();
        return new ByteArrayEntity(bytes, ContentType.create(type, StandardCharsets.UTF_8));
    }

    private java.util.List<String> authenticate(UUID workspace, UUID actor, JsonNode config, URI destination,
            HttpUriRequestBase request) {
        var authentication = config.path("authentication").asText("NONE");
        if ("NONE".equals(authentication) || authentication.isBlank()) return java.util.List.of();
        IntegrationCredentials.Type type;
        UUID credential;
        try {
            type = IntegrationCredentials.Type.valueOf(authentication);
            credential = UUID.fromString(config.path("credentialRef").asText());
        } catch (IllegalArgumentException malformed) {
            throw invalid();
        }
        if (!Set.of(IntegrationCredentials.Type.BASIC, IntegrationCredentials.Type.BEARER_TOKEN,
                IntegrationCredentials.Type.API_KEY, IntegrationCredentials.Type.OAUTH2).contains(type) || !"https".equalsIgnoreCase(destination.getScheme())) {
            throw invalid();
        }
        var secret = credentials.resolve(workspace, actor, credential, type);
        var allowed = destination(secret.path("origin").asText());
        if (!allowed.getHost().equalsIgnoreCase(destination.getHost())
                || effectivePort(allowed) != effectivePort(destination) || !"https".equalsIgnoreCase(allowed.getScheme())) {
            throw failure("HTTP_CREDENTIAL_ORIGIN", "The credential is assigned to a different origin.");
        }
        var values = new ArrayList<String>();
        switch (type) {
            case BASIC -> {
                var username = scalar(secret.path("username"));
                var password = scalar(secret.path("password"));
                if (username.isBlank() || username.contains(":") || password.isEmpty()) throw invalid();
                var encoded = Base64.getEncoder().encodeToString((username + ":" + password).getBytes(StandardCharsets.UTF_8));
                request.setHeader("Authorization", "Basic " + encoded);
                values.add(password);
                values.add(encoded);
            }
            case BEARER_TOKEN -> {
                var token = scalar(secret.path("token"));
                if (token.isBlank()) throw invalid();
                request.setHeader("Authorization", "Bearer " + token);
                values.add(token);
            }
            case API_KEY -> {
                var name = headerName(secret.path("header").asText());
                var key = scalar(secret.path("key"));
                if (BLOCKED_HEADERS.contains(name.toLowerCase(Locale.ROOT)) || key.isBlank()) throw invalid();
                request.setHeader(name, key);
                values.add(key);
            }
            case OAUTH2 -> {
                var token = clientCredentials(secret);
                request.setHeader("Authorization", "Bearer " + token);
                values.add(token);
                values.add(secret.path("clientSecret").asText());
            }
            default -> throw invalid();
        }
        return values;
    }

    private void signWebhook(UUID workspace, UUID actor, JsonNode config, URI destination,
            HttpUriRequestBase request, java.util.List<String> secrets) {
        var reference = config.path("signingCredentialRef").asText();
        var event = config.path("eventId").asText();
        if (!event.isBlank() && !event.matches("[A-Za-z0-9._-]{1,128}")) throw invalid();
        if (!event.isBlank()) request.setHeader("X-Event-ID", event);
        if (reference.isBlank()) return;
        var path = destination.getPath();
        var key = path.substring(path.lastIndexOf('/') + 1);
        if (!key.matches("whk_[A-Za-z0-9_-]{32}") || event.isBlank()
                || !"https".equalsIgnoreCase(destination.getScheme())
                || !Set.of("POST", "PUT", "PATCH").contains(request.getMethod())) throw invalid();
        UUID credential;
        try {
            credential = UUID.fromString(reference);
        } catch (IllegalArgumentException invalid) {
            throw invalid();
        }
        var secret = credentials.resolve(workspace, actor, credential, IntegrationCredentials.Type.WEBHOOK_SECRET)
                .path("secret").asText();
        var timestamp = Long.toString(java.time.Instant.now().getEpochSecond());
        try {
            var entity = request.getEntity();
            var body = entity == null ? new byte[0] : entity.getContent().readNBytes(LIMIT + 1);
            if (body.length > LIMIT) throw invalid();
            var signature = WebhookSignature.sign(WebhookSignature.secret(secret), key, request.getMethod(), event, timestamp, body);
            request.setHeader("X-FlowForge-Timestamp", timestamp);
            request.setHeader("X-FlowForge-Signature", signature);
            secrets.add(secret);
            secrets.add(signature);
        } catch (IOException | UnsupportedOperationException unavailable) {
            throw invalid();
        }
    }

    private String clientCredentials(JsonNode secret) {
        var endpoint = destination(secret.path("tokenUrl").asText());
        if (!"https".equalsIgnoreCase(endpoint.getScheme()) || endpoint.getRawQuery() != null) throw invalid();
        validateLiteral(endpoint);
        var clientId = scalar(secret.path("clientId"));
        var clientSecret = scalar(secret.path("clientSecret"));
        var scope = secret.path("scope");
        if (clientId.isBlank() || clientSecret.isBlank() || clientId.length() > 1024 || clientSecret.length() > 4096) {
            throw invalid();
        }
        var request = new HttpUriRequestBase("POST", endpoint);
        var form = json.createObjectNode().put("grant_type", "client_credentials");
        if (scope.isTextual() && !scope.asText().isBlank()) form.put("scope", scalar(scope));
        request.setEntity(entity("application/x-www-form-urlencoded", form));
        var identity = java.net.URLEncoder.encode(clientId, StandardCharsets.UTF_8) + ":"
                + java.net.URLEncoder.encode(clientSecret, StandardCharsets.UTF_8);
        request.setHeader("Authorization", "Basic " + Base64.getEncoder().encodeToString(identity.getBytes(StandardCharsets.US_ASCII)));
        request.setHeader("Accept", "application/json");
        request.setConfig(RequestConfig.custom().setConnectionRequestTimeout(Timeout.ofSeconds(3))
                .setResponseTimeout(Timeout.ofSeconds(10)).setRedirectsEnabled(false).build());
        var deadline = cancellation.schedule(request::cancel, 12, TimeUnit.SECONDS);
        try {
            return client.execute(request, response -> {
                if (response.getCode() != 200 || response.getEntity() == null) throw oauthFailure();
                var bytes = response.getEntity().getContent().readNBytes(16_385);
                if (bytes.length > 16_384) {
                    request.cancel();
                    throw oauthFailure();
                }
                var token = json.readTree(bytes);
                if (token == null || !"Bearer".equalsIgnoreCase(token.path("token_type").asText())) throw oauthFailure();
                var access = token.path("access_token").asText();
                if (!access.matches("[A-Za-z0-9._~+/-]{1,4096}=*")) throw oauthFailure();
                return access;
            });
        } catch (IOException unavailable) {
            throw oauthFailure();
        } finally {
            deadline.cancel(false);
        }
    }

    private ApiFailure oauthFailure() {
        return new ApiFailure(HttpStatus.BAD_GATEWAY, "OAUTH_TOKEN_FAILED", "The OAuth provider did not return a usable access token.");
    }

    private void validateLiteral(URI destination) {
        var host = destination.getHost();
        if (host.startsWith("[") || host.matches("[0-9.]+")) {
            try {
                dns.resolve(host);
            } catch (UnknownHostException rejected) {
                throw failure("HTTP_DESTINATION_UNAVAILABLE", "The outbound destination is unavailable or prohibited.");
            }
        }
    }

    private int effectivePort(URI uri) {
        return effectivePort(uri.getScheme(), uri.getPort());
    }

    private int effectivePort(String scheme, int port) {
        return port == -1 ? ("https".equalsIgnoreCase(scheme) ? 443 : 80) : port;
    }

    private final class SameOriginRedirects extends DefaultRedirectStrategy {
        @Override
        public URI getLocationURI(HttpRequest request, HttpResponse response, HttpContext context) throws HttpException {
            var target = super.getLocationURI(request, response, context);
            var checked = destination(target.toASCIIString());
            validateLiteral(checked);
            return checked;
        }

        @Override
        public boolean isRedirectAllowed(HttpHost current, HttpHost target, HttpRequest redirect, HttpContext context) {
            return current != null && target != null
                    && current.getSchemeName().equalsIgnoreCase(target.getSchemeName())
                    && current.getHostName().equalsIgnoreCase(target.getHostName())
                    && effectivePort(current.getSchemeName(), current.getPort()) == effectivePort(target.getSchemeName(), target.getPort())
                    && super.isRedirectAllowed(current, target, redirect, context);
        }
    }

    private URI destination(String url) {
        try {
            var uri = URI.create(url);
            if (uri.getHost() == null || uri.getRawUserInfo() != null || uri.getRawFragment() != null
                    || !Set.of("http", "https").contains(uri.getScheme().toLowerCase(Locale.ROOT))
                    || uri.getPort() == 0 || uri.getPort() > 65535 || url.length() > 4096) throw invalid();
            if (uri.getQuery() != null) {
                for (var pair : uri.getQuery().split("&")) if (sensitive(pair.split("=", 2)[0])) throw invalid();
            }
            return uri;
        } catch (IllegalArgumentException | NullPointerException malformed) {
            throw invalid();
        }
    }

    private Set<java.util.Map.Entry<String, JsonNode>> objectProperties(JsonNode value) {
        if (value.isMissingNode() || value.isNull()) return Set.of();
        if (!value.isObject() || value.size() > 50) throw invalid();
        return value.properties();
    }

    private String scalar(JsonNode node) {
        if (!node.isValueNode() || node.isNull()) throw invalid();
        var value = node.asText();
        if (value.length() > 8192 || value.chars().anyMatch(character -> character < 32 || character == 127)) throw invalid();
        return value;
    }

    private String headerName(String name) {
        if (!name.matches("[A-Za-z0-9!#$%&'*+.^_|~-]{1,128}")) throw invalid();
        return name;
    }

    private boolean sensitive(String name) {
        var normalized = name.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
        return normalized.contains("secret") || normalized.contains("password") || normalized.contains("token")
                || normalized.contains("apikey") || normalized.contains("authorization") || normalized.contains("cookie");
    }

    private String redact(String value, java.util.List<String> secrets) {
        return secrets.stream().anyMatch(value::contains) ? "[Redacted]" : value;
    }

    private JsonNode scrub(JsonNode value, java.util.List<String> secrets, int depth) {
        if (depth > 32) throw failure("HTTP_INVALID_RESPONSE", "The upstream JSON is too deeply nested.");
        if (value.isObject()) {
            var copy = json.createObjectNode();
            for (var entry : value.properties()) {
                var key = redact(entry.getKey(), secrets);
                if (sensitive(key)) copy.put(key, "[Redacted]");
                else copy.set(key, scrub(entry.getValue(), secrets, depth + 1));
            }
            return copy;
        }
        if (value.isArray()) {
            var copy = json.createArrayNode();
            value.forEach(item -> copy.add(scrub(item, secrets, depth + 1)));
            return copy;
        }
        if (value.isValueNode() && "[Redacted]".equals(redact(value.asText(), secrets))) {
            return json.getNodeFactory().textNode("[Redacted]");
        }
        return value;
    }

    private ApiFailure invalid() {
        return failure("INVALID_HTTP_CONFIGURATION", "Invalid HTTP request configuration.");
    }

    private ApiFailure failure(String code, String message) {
        return new ApiFailure(HttpStatus.BAD_REQUEST, code, message);
    }
}
