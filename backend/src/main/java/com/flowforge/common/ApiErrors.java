package com.flowforge.common;

import jakarta.servlet.http.HttpServletRequest;
import java.util.LinkedHashMap;
import java.util.Map;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ResponseEntity;
import org.springframework.web.context.request.ServletWebRequest;
import org.springframework.web.context.request.WebRequest;

@RestControllerAdvice
public class ApiErrors extends ResponseEntityExceptionHandler {
    public static ProblemDetail problem(HttpStatusCode status, String code, String message,
                                        HttpServletRequest request, Map<String, String> fields) {
        var problem = ProblemDetail.forStatusAndDetail(status, message);
        problem.setProperty("code", code);
        problem.setProperty("message", message);
        problem.setProperty("fieldErrors", fields);
        problem.setProperty("correlationId", request.getAttribute("correlationId"));
        return problem;
    }

    @Override
    protected ResponseEntity<Object> handleExceptionInternal(Exception exception, Object body,
            HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        var fields = new LinkedHashMap<String, String>();
        if (exception instanceof MethodArgumentNotValidException validation) {
            validation.getBindingResult().getFieldErrors()
                    .forEach(error -> fields.putIfAbsent(error.getField(), error.getDefaultMessage()));
        }
        var message = status.is5xxServerError() ? "The request could not be completed." : "Check the request and try again.";
        return super.handleExceptionInternal(exception,
                problem(status, "HTTP_" + status.value(), message, ((ServletWebRequest) request).getRequest(), fields),
                headers, status, request);
    }

    @ExceptionHandler(ApiFailure.class)
    ProblemDetail apiFailure(ApiFailure failure, HttpServletRequest request) {
        return problem(failure.status(), failure.code(), failure.getMessage(), request, Map.of());
    }

    @ExceptionHandler(Exception.class)
    ProblemDetail unexpected(Exception exception, HttpServletRequest request) {
        LoggerFactory.getLogger(ApiErrors.class).error("Request failed with {}", exception.getClass().getSimpleName());
        return problem(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_ERROR", "The request could not be completed.", request, Map.of());
    }
}
