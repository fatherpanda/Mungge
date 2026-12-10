package com.fnthero.manhwacloud.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import java.util.Optional;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Authenticates incoming requests from the HttpOnly `MANHWA_AUTH` JWT cookie
 * and verifies `users.token_version` using the short-TTL {@link UserAuthCache}.
 */
@Component
public class JwtCookieAuthFilter extends OncePerRequestFilter {

    private final JwtTokenService jwtTokenService;
    private final UserAuthCache userAuthCache;

    public JwtCookieAuthFilter(JwtTokenService jwtTokenService, UserAuthCache userAuthCache) {
        this.jwtTokenService = jwtTokenService;
        this.userAuthCache = userAuthCache;
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {
        if (SecurityContextHolder.getContext().getAuthentication() == null) {
            extractAuthCookie(request)
                    .flatMap(jwtTokenService::parseToken)
                    .ifPresent(this::authenticateIfVersionMatches);
        }
        filterChain.doFilter(request, response);
    }

    private void authenticateIfVersionMatches(JwtTokenService.JwtClaims claims) {
        Optional<UserAuthCache.CachedUserAuth> userOpt = userAuthCache.get(claims.userId());
        if (userOpt.isEmpty()) {
            return;
        }
        UserAuthCache.CachedUserAuth user = userOpt.get();
        if (user.tokenVersion() != claims.tokenVersion()) {
            return; // Revoked token
        }
        AuthenticatedUser principal = new AuthenticatedUser(
                user.userId(),
                user.username(),
                user.role(),
                user.maxAgeRating()
        );
        List<SimpleGrantedAuthority> authorities = List.of(new SimpleGrantedAuthority("ROLE_" + user.role()));
        UsernamePasswordAuthenticationToken auth =
                new UsernamePasswordAuthenticationToken(principal, null, authorities);
        SecurityContextHolder.getContext().setAuthentication(auth);
    }

    private static Optional<String> extractAuthCookie(HttpServletRequest request) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) {
            return Optional.empty();
        }
        for (Cookie cookie : cookies) {
            if (JwtTokenService.AUTH_COOKIE_NAME.equals(cookie.getName())) {
                return Optional.ofNullable(cookie.getValue());
            }
        }
        return Optional.empty();
    }
}
