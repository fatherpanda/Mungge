package com.fnthero.manhwacloud.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.util.matcher.AntPathRequestMatcher;
import org.springframework.security.web.util.matcher.OrRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.UrlPathHelper;

@Component
public class KavitaApiKey {

    public static final String AUTHORITY = "KAVITA_API";
    public static final RequestMatcher FOLDER_SCAN = route("/api/Library/scan-folder", "POST");
    public static final RequestMatcher HEADER_ROUTES = new OrRequestMatcher(
            route("/api/Server/server-info", "GET"), route("/api/Search/search", "GET"),
            route("/api/Library/libraries", "GET"), route("/api/Library/scan", "POST"),
            route("/api/Series/volumes", "GET"), route("/api/Series/scan", "POST"),
            route("/api/Chapter/update", "POST"), route("/api/Upload/series", "POST"),
            route("/api/Upload/volume", "POST"), route("/api/Upload/chapter", "POST"));

    private final byte[] key;

    public KavitaApiKey(@Value("${manhwa.kavita.api-key:}") String key) {
        this.key = key.trim().getBytes(StandardCharsets.UTF_8);
    }

    public boolean matches(String candidate) {
        return key.length > 0 && candidate != null
                && MessageDigest.isEqual(key, candidate.getBytes(StandardCharsets.UTF_8));
    }

    public OncePerRequestFilter headerFilter() {
        return new OncePerRequestFilter() {
            @Override
            protected boolean shouldNotFilter(HttpServletRequest request) {
                return !HEADER_ROUTES.matches(request);
            }

            @Override
            protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
                    throws ServletException, IOException {
                if (!matches(request.getHeader("X-Api-Key"))) {
                    response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
                    return;
                }
                SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
                        "kavita-integration", null, List.of(new SimpleGrantedAuthority(AUTHORITY))));
                chain.doFilter(request, response);
            }
        };
    }

    private static RequestMatcher route(String path, String method) {
        return new AntPathRequestMatcher(path, method, false, UrlPathHelper.defaultInstance);
    }
}
