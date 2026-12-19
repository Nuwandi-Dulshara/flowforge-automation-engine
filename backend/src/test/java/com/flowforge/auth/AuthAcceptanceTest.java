package com.flowforge.auth;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.flowforge.audit.SecurityMail;
import com.flowforge.security.OpaqueTokens;
import jakarta.servlet.http.Cookie;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc(print = org.springframework.boot.test.autoconfigure.web.servlet.MockMvcPrint.NONE)
@ActiveProfiles("test")
@EnabledIfEnvironmentVariable(named = "TEST_DB_URL", matches = "(?i).*;databaseName=FlowForge_Test(?:;.*)?")
class AuthAcceptanceTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired SecurityMail queue;
    @Autowired JdbcTemplate db;
    @Autowired OpaqueTokens tokens;
    @MockitoBean JavaMailSender smtp;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("JWT_SIGNING_KEY", AuthAcceptanceTest::key);
        registry.add("APP_ENCRYPTION_KEY", AuthAcceptanceTest::key);
        registry.add("APP_PUBLIC_URL", () -> "http://localhost:5173");
        registry.add("FLOWFORGE_MAIL_POLL_MS", () -> "3600000");
        registry.add("TEST_DB_USERNAME", () -> System.getenv().getOrDefault("TEST_DB_USERNAME", ""));
        registry.add("TEST_DB_PASSWORD", () -> System.getenv().getOrDefault("TEST_DB_PASSWORD", ""));
        registry.add("spring.flyway.url", () -> System.getenv("TEST_DB_URL"));
        registry.add("spring.flyway.user", () -> System.getenv().getOrDefault("TEST_DB_USERNAME", ""));
        registry.add("spring.flyway.password", () -> System.getenv().getOrDefault("TEST_DB_PASSWORD", ""));
    }

    @Test
    void registrationRefreshReusePasswordResetAndOwnership() throws Exception {
        String first = randomEmail();
        String second = randomEmail();
        String original = "violet-castle-road-127";
        String updated = "thunder-lake-lantern-93";
        var signup = Map.of("email", first, "displayName", "First Tester", "password", original);
        mvc.perform(postJson("/auth/register", signup)).andExpect(status().isCreated());
        mvc.perform(postJson("/auth/register", signup)).andExpect(status().isConflict());
        var verification = mailToken(first, "/verify-email");
        mvc.perform(postJson("/auth/verify-email", Map.of("token", verification))).andExpect(status().isNoContent());
        mvc.perform(postJson("/auth/verify-email", Map.of("token", verification))).andExpect(status().isBadRequest());

        mvc.perform(postJson("/auth/login", Map.of("email", first, "password", original)))
                .andExpect(status().isForbidden());
        var login = login(first, original);
        var oldCookie = login.getResponse().getCookie("flowforge_refresh");
        assertNotNull(oldCookie);
        assertTrue(oldCookie.isHttpOnly());
        assertEquals(-1, oldCookie.getMaxAge());
        String firstAccess = access(login);
        mvc.perform(get("/api/v1/users/me").header("Authorization", bearer(firstAccess)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.email").value(first));
        mvc.perform(get("/api/v1/admin/users").header("Authorization", bearer(firstAccess)))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/users/me").header("Authorization", "Bearer bad.jwt.value"))
                .andExpect(status().isUnauthorized());

        mvc.perform(postJson("/auth/register", Map.of("email", second, "displayName", "Second Tester", "password", original)))
                .andExpect(status().isCreated());
        mvc.perform(postJson("/auth/verify-email", Map.of("token", mailToken(second, "/verify-email"))))
                .andExpect(status().isNoContent());
        var secondAccess = access(login(second, original));
        String otherSession = json.readTree(mvc.perform(get("/api/v1/users/me/sessions")
                .header("Authorization", bearer(secondAccess))).andExpect(status().isOk()).andReturn()
                .getResponse().getContentAsString()).get(0).get("id").asText();
        mvc.perform(delete("/api/v1/users/me/sessions/" + otherSession).header("Authorization", bearer(firstAccess)))
                .andExpect(status().isNotFound());

        var rotated = refresh(oldCookie).andExpect(status().isOk()).andReturn();
        String rotatedAccess = access(rotated);
        refresh(oldCookie).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/users/me").header("Authorization", bearer(rotatedAccess)))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/users/me").header("Authorization", bearer(secondAccess))).andExpect(status().isOk());

        mvc.perform(postJson("/auth/forgot-password", Map.of("email", first))).andExpect(status().isAccepted());
        mvc.perform(postJson("/auth/forgot-password", Map.of("email", randomEmail()))).andExpect(status().isAccepted());
        var reset = mailToken(first, "/reset-password");
        mvc.perform(postJson("/auth/reset-password", Map.of("token", reset, "newPassword", updated)))
                .andExpect(status().isNoContent());
        mvc.perform(postJson("/auth/reset-password", Map.of("token", reset, "newPassword", updated)))
                .andExpect(status().isBadRequest());
        var newLogin = login(first, updated);
        db.update("UPDATE users SET status = 'DISABLED' WHERE normalized_email = ?", first);
        mvc.perform(get("/api/v1/users/me").header("Authorization", bearer(access(newLogin))))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void contactPersistsAndRejectsInvalidForm() throws Exception {
        String sender = randomEmail();
        mvc.perform(postJson("/public/contact", Map.of("name", "Test sender", "email", sender, "subject", "Setup",
                "message", "I would like to learn more."))).andExpect(status().isAccepted());
        assertEquals(1, db.queryForObject("SELECT COUNT(*) FROM contact_messages WHERE email = ?", Integer.class, sender));
        mvc.perform(postJson("/public/contact", Map.of("email", "bad")))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.fieldErrors.email").isString());
    }

    @Test
    void expiredEmailProofDoesNotVerifyAccount() throws Exception {
        var email = randomEmail();
        mvc.perform(postJson("/auth/register", Map.of("email", email, "displayName", "Expiry Tester",
                "password", "violet-castle-road-127"))).andExpect(status().isCreated());
        var token = mailToken(email, "/verify-email");
        db.update("UPDATE email_verification_tokens SET expires_at = DATEADD(minute, -1, SYSUTCDATETIME()) WHERE token_hash = ?",
                tokens.hash(token));
        mvc.perform(postJson("/auth/verify-email", Map.of("token", token))).andExpect(status().isBadRequest());
    }

    @Test
    void temporaryLockoutAndOversizedAvatar() throws Exception {
        var email = randomEmail();
        var original = "violet-castle-road-127";
        mvc.perform(postJson("/auth/register", Map.of("email", email, "displayName", "Lockout Tester",
                "password", original))).andExpect(status().isCreated());
        mvc.perform(postJson("/auth/verify-email", Map.of("token", mailToken(email, "/verify-email"))))
                .andExpect(status().isNoContent());
        var token = access(login(email, original));
        var largeImage = new MockMultipartFile("file", "oversize.png", "image/png", new byte[2_097_153]);
        mvc.perform(multipart("/api/v1/users/me/avatar").file(largeImage).header("Authorization", bearer(token)))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_AVATAR"));
        for (int i = 0; i < 5; i++) {
            mvc.perform(postJson("/auth/login", Map.of("email", email, "password", "wrong-password")).with(csrf()))
                    .andExpect(status().isUnauthorized());
        }
        mvc.perform(postJson("/auth/login", Map.of("email", email, "password", original)).with(csrf()))
                .andExpect(status().isUnauthorized());
        db.update("UPDATE users SET locked_until = DATEADD(second, -1, SYSUTCDATETIME()) WHERE normalized_email = ?", email);
        login(email, original);
    }

    @Test
    void contactFloodIsThrottled() throws Exception {
        var request = Map.of("name", "Rate Tester", "email", randomEmail(), "subject", "Rate limit", "message", "Testing");
        for (int i = 0; i < 5; i++) {
            mvc.perform(postJson("/public/contact", request).with(mock -> {
                mock.setRemoteAddr("192.0.2.10");
                return mock;
            })).andExpect(status().isAccepted());
        }
        mvc.perform(postJson("/public/contact", request).with(mock -> {
            mock.setRemoteAddr("192.0.2.10");
            return mock;
        })).andExpect(status().isTooManyRequests()).andExpect(header().exists("Retry-After"));
    }

    @Test
    void administratorCanListUsersAndCannotDisableTheLastAdmin() throws Exception {
        var email = randomEmail();
        var password = "violet-castle-road-127";
        mvc.perform(postJson("/auth/register", Map.of("email", email, "displayName", "Admin Tester", "password", password)))
                .andExpect(status().isCreated());
        mvc.perform(postJson("/auth/verify-email", Map.of("token", mailToken(email, "/verify-email"))))
                .andExpect(status().isNoContent());
        var id = db.queryForObject("SELECT CONVERT(nvarchar(36), id) FROM users WHERE normalized_email = ?", String.class, email);
        db.update("INSERT INTO user_roles (user_id, role_id) SELECT ?, id FROM roles WHERE code = 'SUPER_ADMIN'", id);
        try {
            var access = access(login(email, password));
            mvc.perform(get("/api/v1/admin/users").header("Authorization", bearer(access))).andExpect(status().isOk());
            mvc.perform(patch("/api/v1/admin/users/" + id + "/status").header("Authorization", bearer(access))
                            .contentType("application/json").content("{\"active\":false}"))
                    .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("LAST_ADMIN"));
        } finally {
            db.update("DELETE FROM user_roles WHERE user_id = ?", id);
        }
    }

    private MvcResult login(String email, String password) throws Exception {
        return mvc.perform(postJson("/auth/login", Map.of("email", email, "password", password)).with(csrf()))
                .andExpect(status().isOk()).andReturn();
    }

    private org.springframework.test.web.servlet.ResultActions refresh(Cookie cookie) throws Exception {
        return mvc.perform(post("/api/v1/auth/refresh").cookie(cookie).with(csrf()));
    }

    private String access(MvcResult result) throws Exception {
        return json.readTree(result.getResponse().getContentAsString()).get("accessToken").asText();
    }

    private MockHttpServletRequestBuilder postJson(String path, Map<String, ?> body) throws Exception {
        return post("/api/v1" + path).contentType("application/json").content(json.writeValueAsBytes(body));
    }

    private String mailToken(String recipient, String path) {
        for (int batch = 0; batch < 4; batch++) queue.deliver();
        var sent = ArgumentCaptor.forClass(SimpleMailMessage.class);
        verify(smtp, atLeastOnce()).send(sent.capture());
        return sent.getAllValues().stream()
                .filter(message -> message.getTo() != null && recipient.equals(message.getTo()[0]))
                .flatMap(message -> message.getText().lines())
                .filter(line -> line.contains(path + "?token="))
                .map(line -> line.substring(line.indexOf("?token=") + 7))
                .findFirst().orElseThrow();
    }

    private static String bearer(String token) { return "Bearer " + token; }
    private static String randomEmail() { return UUID.randomUUID() + "@example.test"; }
    private static String key() {
        var bytes = new byte[32];
        new SecureRandom().nextBytes(bytes);
        return Base64.getEncoder().encodeToString(bytes);
    }
}
