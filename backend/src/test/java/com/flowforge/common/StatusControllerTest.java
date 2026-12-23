package com.flowforge.common;

import com.flowforge.config.SecurityConfig;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.test.context.support.WithMockUser;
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
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string("Referrer-Policy", "no-referrer"))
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
        for (String contentType : new String[]{"application/json", "Application/JSON", "application/vnd.flowforge+json"}) {
            mvc.perform(post("/api/v1/public/status").contentType(contentType).content(" ".repeat(65537)))
                    .andExpect(status().isPayloadTooLarge())
                    .andExpect(jsonPath("$.code").value("REQUEST_SIZE"));
        }
    }
    @Test void rejectsUnknownOrigin() throws Exception {
        mvc.perform(get("/api/v1/public/status").header("Origin", "https://untrusted.example"))
                .andExpect(status().isForbidden());
    }

    @Test void allowsConfiguredOrigin() throws Exception {
        mvc.perform(get("/api/v1/public/status").header("Origin", "http://localhost:5173"))
                .andExpect(status().isOk())
                .andExpect(header().string("Access-Control-Allow-Origin", "http://localhost:5173"))
                .andExpect(header().string("Access-Control-Allow-Credentials", "true"));
    }

    @Test void requiresCsrfForCookieBasedSessionEndpoints() throws Exception {
        for (String endpoint : new String[]{"login", "refresh", "logout", "mfa/challenge"}) {
            mvc.perform(post("/api/v1/auth/" + endpoint))
                    .andExpect(status().isForbidden());
        }
    }

    @Test
    @WithMockUser(authorities = "WORKFLOW_VIEW")
    void rejectsWorkspaceUserFromPlatformAdministration() throws Exception {
        mvc.perform(get("/api/v1/admin/users"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }
}
