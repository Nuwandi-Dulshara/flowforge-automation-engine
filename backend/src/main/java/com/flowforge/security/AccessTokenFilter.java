package com.flowforge.security;

import com.flowforge.auth.AuthRepository;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.UUID;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.web.filter.OncePerRequestFilter;

public class AccessTokenFilter extends OncePerRequestFilter {
    private final AccessTokens access;
    private final AuthRepository sessions;

    public AccessTokenFilter(AccessTokens access, AuthRepository sessions) {
        this.access = access;
        this.sessions = sessions;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        var header = request.getHeader("Authorization");
        if (header != null && header.startsWith("Bearer ")) {
            authenticate(header.substring(7));
        }
        chain.doFilter(request, response);
    }

    private void authenticate(String token) {
        try {
            var jwt = access.read(token);
            if (jwt.getSubject() == null || jwt.getClaimAsString("sid") == null) return;
            var user = UUID.fromString(jwt.getSubject());
            var family = UUID.fromString(jwt.getClaimAsString("sid"));
            if (!sessions.live(user, family)) return;
            var permissions = sessions.permissions(user).stream().map(SimpleGrantedAuthority::new).toList();
            var principal = new AccountPrincipal(user, family);
            SecurityContextHolder.getContext().setAuthentication(
                    UsernamePasswordAuthenticationToken.authenticated(principal, null, permissions));
        } catch (JwtException | IllegalArgumentException error) {
            SecurityContextHolder.clearContext();
        }
    }
}
