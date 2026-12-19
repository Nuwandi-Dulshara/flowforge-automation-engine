package com.flowforge.common;

import com.flowforge.config.SecurityConfig;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;

@WebMvcTest(value = StatusController.class, properties = "flowforge.allowed-origins=http://localhost:5173")
@Import(SecurityConfig.class)
class StatusControllerTest {
    @Autowired MockMvc mvc;

    @Test void exposesMinimalStatus() throws Exception {
        mvc.perform(get("/api/v1/public/status"))
                .andExpect(status().isOk())
                .andExpect(header().exists("X-Correlation-ID"))
                .andExpect(jsonPath("$.status").value("UP"));
    }

    @Test void rejectsUnauthenticatedAccess() throws Exception {
        mvc.perform(get("/api/v1/admin/users"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTH_REQUIRED"));
    }

    @Test void reportsInvalidMethodUsingProblemDetails() throws Exception {
        mvc.perform(post("/api/v1/public/status")
                        .with(csrf()))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(jsonPath("$.code").value("HTTP_405"))
                .andExpect(jsonPath("$.fieldErrors").isMap())
                .andExpect(jsonPath("$.correlationId").isString());
    }

    @Test void rejectsOversizedJsonBeforeDispatch() throws Exception {
        mvc.perform(post("/api/v1/public/status").contentType("application/json").content(" ".repeat(65537)))
                .andExpect(status().isPayloadTooLarge())
                .andExpect(jsonPath("$.code").value("REQUEST_SIZE"));
    }
    @Test void rejectsUnknownOrigin() throws Exception {
        mvc.perform(get("/api/v1/public/status").header("Origin", "https://untrusted.example"))
                .andExpect(status().isForbidden());
    }
}
