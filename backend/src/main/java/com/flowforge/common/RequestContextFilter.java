package com.flowforge.common;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Map;
import java.util.UUID;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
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
            if (contentType != null && contentType.startsWith("application/json")) {
                var length = request.getContentLengthLong();
                if (length < 0 || length > 65536) {
                    response.setStatus(HttpStatus.PAYLOAD_TOO_LARGE.value());
                    response.setContentType("application/problem+json");
                    json.writeValue(response.getOutputStream(), ApiErrors.problem(HttpStatus.PAYLOAD_TOO_LARGE,
                            "REQUEST_SIZE", "JSON requires a length of at most 64 KiB.", request, Map.of()));
                    return;
                }
            }
            chain.doFilter(request, response);
        }
    }
}
