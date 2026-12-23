package com.flowforge.common;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.InvalidMediaTypeException;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

@Component("flowForgeRequestContextFilter")
@Order(Ordered.HIGHEST_PRECEDENCE)
public class RequestContextFilter extends OncePerRequestFilter {
    private final ObjectMapper json;

    public RequestContextFilter(ObjectMapper json) {
        this.json = json;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        var id = UUID.randomUUID().toString();
        request.setAttribute("correlationId", id);
        response.setHeader("X-Correlation-ID", id);
        try (var ignored = MDC.putCloseable("correlationId", id)) {
            var contentType = request.getContentType();
            if (isJson(contentType)) {
                var length = request.getContentLengthLong();
                var path = request.getRequestURI().substring(request.getContextPath().length());
                var scripts = path.matches("/api/v1/workspaces/[^/]+/scripts(?:/.*)?");
                var limit = scripts ? 131_072 : 65_536;
                if ((length < 0 && !path.startsWith("/api/v1/hooks/")) || length > limit) {
                    response.setStatus(HttpStatus.PAYLOAD_TOO_LARGE.value());
                    response.setContentType("application/problem+json");
                    json.writeValue(response.getOutputStream(), ApiErrors.problem(HttpStatus.PAYLOAD_TOO_LARGE,
                            "REQUEST_SIZE", "JSON requires a length of at most " + (limit / 1024) + " KiB.", request, Map.of()));
                    return;
                }
            }
            chain.doFilter(request, response);
        }
    }

    private static boolean isJson(String contentType) {
        if (contentType == null) return false;
        try {
            var type = MediaType.parseMediaType(contentType);
            var subtype = type.getSubtype().toLowerCase(Locale.ROOT);
            return type.getType().equalsIgnoreCase("application")
                    && (subtype.equals("json") || subtype.endsWith("+json"));
        } catch (InvalidMediaTypeException invalid) {
            return false;
        }
    }
}
