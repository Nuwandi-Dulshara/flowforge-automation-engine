package com.flowforge.contact;

import com.flowforge.common.ApiErrors;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class ContactController {
    private final ContactService service;

    public ContactController(ContactService service) {
        this.service = service;
    }

    @PostMapping("/api/v1/public/contact")
    ResponseEntity<?> submit(@Valid @RequestBody ContactRequest message, HttpServletRequest request) {
        if (service.submit(request.getRemoteAddr(), message)) {
            return ResponseEntity.accepted().build();
        }
        var status = HttpStatus.TOO_MANY_REQUESTS;
        return ResponseEntity.status(status).header("Retry-After", "600")
                .body(ApiErrors.problem(status, "RATE_LIMIT", "Please wait before sending another message.",
                        request, Map.of()));
    }
}
