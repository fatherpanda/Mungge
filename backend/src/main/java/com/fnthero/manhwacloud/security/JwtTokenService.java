package com.fnthero.manhwacloud.security;

import com.fnthero.manhwacloud.config.AppProperties;
import com.fnthero.manhwacloud.domain.UserEntity;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.Optional;
import javax.crypto.SecretKey;
import org.springframework.stereotype.Service;

/**
 * HS256 JWT token issuer and verifier embedding `uid`, `role`, and `tv` (tokenVersion)
 * for immediate server-side revocation on logout or permission change.
 */
@Service
public class JwtTokenService {

    public static final String AUTH_COOKIE_NAME = "MANHWA_AUTH";
    public static final Duration TOKEN_TTL = Duration.ofDays(7);
    public static final int MIN_SECRET_BYTES = 32;

    private final SecretKey signingKey;

    public JwtTokenService(AppProperties appProperties) {
        String rawSecret = appProperties.security() != null ? appProperties.security().jwtSecret() : null;
        this.signingKey = deriveKey(rawSecret);
    }

    public String createToken(UserEntity user) {
        Instant now = Instant.now();
        Instant expiry = now.plus(TOKEN_TTL);
        return Jwts.builder()
                .subject(user.getUsername())
                .claim("uid", user.getId())
                .claim("role", user.getRole())
                .claim("tv", user.getTokenVersion())
                .issuedAt(Date.from(now))
                .expiration(Date.from(expiry))
                .signWith(signingKey)
                .compact();
    }

    public Optional<JwtClaims> parseToken(String token) {
        if (token == null || token.isBlank()) {
            return Optional.empty();
        }
        try {
            Claims claims = Jwts.parser()
                    .verifyWith(signingKey)
                    .build()
                    .parseSignedClaims(token)
                    .getPayload();

            Long uid = claims.get("uid", Number.class) != null
                    ? claims.get("uid", Number.class).longValue()
                    : null;
            String role = claims.get("role", String.class);
            Integer tv = claims.get("tv", Number.class) != null
                    ? claims.get("tv", Number.class).intValue()
                    : null;

            if (uid == null || role == null || tv == null || claims.getSubject() == null) {
                return Optional.empty();
            }
            return Optional.of(new JwtClaims(uid, claims.getSubject(), role, tv));
        } catch (JwtException | IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    private static SecretKey deriveKey(String rawSecret) {
        if (rawSecret == null || rawSecret.isBlank()) {
            throw new IllegalStateException("MANHWA_JWT_SECRET must be configured with at least 32 bytes");
        }
        byte[] keyBytes = rawSecret.getBytes(StandardCharsets.UTF_8);
        if (keyBytes.length < MIN_SECRET_BYTES) {
            throw new IllegalStateException("MANHWA_JWT_SECRET must be configured with at least 32 bytes");
        }
        return Keys.hmacShaKeyFor(keyBytes);
    }

    public record JwtClaims(long userId, String username, String role, int tokenVersion) {
    }
}
