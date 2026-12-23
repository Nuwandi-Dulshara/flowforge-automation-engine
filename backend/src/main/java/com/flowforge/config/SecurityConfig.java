package com.flowforge.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.flowforge.common.ApiErrors;
import com.flowforge.auth.AuthRepository;
import com.flowforge.security.AccessTokenFilter;
import com.flowforge.security.AccessTokens;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.security.web.authentication.AnonymousAuthenticationFilter;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter.ReferrerPolicy;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

@org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication
@Configuration
@EnableMethodSecurity
public class SecurityConfig {
    @Bean
    SecurityFilterChain security(HttpSecurity http, Environment environment, ObjectMapper json,
                                 ObjectProvider<AccessTokens> tokens, ObjectProvider<AuthRepository> sessions) throws Exception {
        var access = tokens.getIfAvailable();
        if (access != null) {
            http.addFilterBefore(new AccessTokenFilter(access, sessions.getObject()), AnonymousAuthenticationFilter.class);
        }
        var csrfCookies = new CookieCsrfTokenRepository();
        csrfCookies.setHeaderName("X-CSRF-TOKEN");
        csrfCookies.setCookiePath("/api/v1/auth");
        csrfCookies.setCookieCustomizer(cookie -> cookie.sameSite("Strict").secure(!environment.acceptsProfiles(Profiles.of("dev", "test"))));
        http.cors(cors -> {})
            .csrf(csrf -> csrf.csrfTokenRepository(csrfCookies)
                    .requireCsrfProtectionMatcher(request -> "POST".equals(request.getMethod())
                            && List.of("/api/v1/auth/login", "/api/v1/auth/refresh", "/api/v1/auth/logout",
                                    "/api/v1/auth/mfa/challenge").contains(request.getRequestURI().substring(request.getContextPath().length()))))
            .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .headers(headers -> headers.referrerPolicy(policy -> policy.policy(ReferrerPolicy.NO_REFERRER)))
            .exceptionHandling(errors -> errors
                .authenticationEntryPoint((request, response, failure) -> write(json, response, HttpStatus.UNAUTHORIZED,
                        ApiErrors.problem(HttpStatus.UNAUTHORIZED, "AUTH_REQUIRED", "Sign in to continue.", request, Map.of())))
                .accessDeniedHandler((request, response, failure) -> write(json, response, HttpStatus.FORBIDDEN,
                        ApiErrors.problem(HttpStatus.FORBIDDEN, "FORBIDDEN", "Access denied.", request, Map.of()))))
            .authorizeHttpRequests(routes -> {
                routes.requestMatchers("/api/v1/hooks/*", "/api/v1/public/status", "/api/v1/public/contact", "/actuator/health",
                        "/api/v1/auth/csrf", "/api/v1/auth/register", "/api/v1/auth/login", "/api/v1/auth/refresh",
                        "/api/v1/auth/logout", "/api/v1/auth/verify-email", "/api/v1/auth/resend-verification",
                        "/api/v1/auth/forgot-password", "/api/v1/auth/reset-password", "/api/v1/auth/mfa/challenge").permitAll();
                if (environment.acceptsProfiles(Profiles.of("dev"))) {
                    routes.requestMatchers("/swagger-ui/**", "/swagger-ui.html", "/v3/api-docs/**").permitAll();
                }
                routes.requestMatchers("/api/v1/admin/**").hasAuthority("PLATFORM_USERS_MANAGE");
                routes.anyRequest().authenticated();
            });
        return http.build();
    }

    private void write(ObjectMapper json, HttpServletResponse response, HttpStatus status, Object problem) throws IOException {
        response.setStatus(status.value());
        response.setContentType("application/problem+json");
        json.writeValue(response.getOutputStream(), problem);
    }

    @Bean
    UrlBasedCorsConfigurationSource corsConfigurationSource(@Value("${flowforge.allowed-origins}") String origins) {
        var cors = new CorsConfiguration();
        cors.setAllowedOrigins(Arrays.stream(origins.split(",")).map(String::trim).toList());
        cors.setAllowCredentials(true);
        cors.setAllowedMethods(List.of("GET", "POST", "PATCH", "PUT", "DELETE", "OPTIONS"));
        cors.setAllowedHeaders(List.of("Authorization", "Content-Type", "X-CSRF-TOKEN", "Idempotency-Key", "Last-Event-ID"));
        cors.setExposedHeaders(List.of("X-Correlation-ID"));
        var source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/api/**", cors);
        return source;
    }
}
