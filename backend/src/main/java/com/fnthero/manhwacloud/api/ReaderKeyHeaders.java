package com.fnthero.manhwacloud.api;

import com.fnthero.manhwacloud.domain.UserEntity;
import com.fnthero.manhwacloud.security.AuthController;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Optional;
import java.util.function.Function;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

final class ReaderKeyHeaders {
    private ReaderKeyHeaders() {}

    static UserEntity resolve(String key, String authorization, Function<String, Optional<UserEntity>> byHash) {
        if (key != null && !key.isBlank()) {
            return lookup(key.trim(), byHash).orElseThrow(ReaderKeyHeaders::unauthorized);
        }
        if (authorization != null && authorization.regionMatches(true, 0, "Bearer ", 0, 7)) {
            return lookup(authorization.substring(7).trim(), byHash).orElseThrow(ReaderKeyHeaders::unauthorized);
        }
        if (authorization != null && authorization.regionMatches(true, 0, "Basic ", 0, 6)) {
            String decoded;
            try {
                decoded = new String(Base64.getDecoder().decode(authorization.substring(6).trim()), StandardCharsets.UTF_8);
            } catch (IllegalArgumentException ex) {
                throw unauthorized();
            }
            int sep = decoded.indexOf(':');
            if (sep >= 0) {
                return lookup(decoded.substring(sep + 1), byHash)
                        .or(() -> lookup(decoded.substring(0, sep), byHash))
                        .orElseThrow(ReaderKeyHeaders::unauthorized);
            }
        }
        throw unauthorized();
    }

    static Optional<UserEntity> lookup(String key, Function<String, Optional<UserEntity>> byHash) {
        if (!key.matches("[A-Za-z0-9_-]{32}")) return Optional.empty();
        return byHash.apply(AuthController.sha256Hex(key));
    }

    static ResponseStatusException unauthorized() {
        return new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid API key");
    }
}
