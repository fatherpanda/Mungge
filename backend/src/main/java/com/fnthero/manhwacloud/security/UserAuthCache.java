package com.fnthero.manhwacloud.security;

import com.fnthero.manhwacloud.domain.UserEntity;
import com.fnthero.manhwacloud.domain.UserRepository;
import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Short-TTL in-memory cache for authenticated user metadata (`tokenVersion`, `role`, `maxAgeRating`)
 * to avoid hitting SQLite on every page image / thumbnail request.
 * Must be invalidated immediately on logout, role/rating/password update, or user deletion.
 */
@Component
public class UserAuthCache {

    static final Duration DEFAULT_TTL = Duration.ofSeconds(45);
    private static final int MAX_ENTRIES_BEFORE_PRUNE = 10_000;

    private final UserRepository userRepository;
    private final long ttlNanos;
    private final ConcurrentHashMap<Long, CacheEntry> cache = new ConcurrentHashMap<>();

    @Autowired
    public UserAuthCache(UserRepository userRepository) {
        this(userRepository, DEFAULT_TTL);
    }

    UserAuthCache(UserRepository userRepository, Duration ttl) {
        this.userRepository = userRepository;
        this.ttlNanos = ttl.toNanos();
    }

    public Optional<CachedUserAuth> get(long userId) {
        long now = System.nanoTime();
        CacheEntry existing = cache.get(userId);
        if (existing != null && now < existing.expiresAtNanos()) {
            return Optional.of(existing.user());
        }

        Optional<UserEntity> found = userRepository.findById(userId);
        if (found.isEmpty()) {
            cache.remove(userId);
            return Optional.empty();
        }

        CachedUserAuth auth = CachedUserAuth.from(found.get());
        if (cache.size() >= MAX_ENTRIES_BEFORE_PRUNE) {
            pruneExpired(now);
        }
        cache.put(userId, new CacheEntry(auth, now + ttlNanos));
        return Optional.of(auth);
    }

    public void invalidate(long userId) {
        cache.remove(userId);
    }

    public void invalidateAll() {
        cache.clear();
    }

    private void pruneExpired(long nowNanos) {
        cache.entrySet().removeIf(entry -> nowNanos >= entry.getValue().expiresAtNanos());
    }

    public record CachedUserAuth(
            long userId,
            String username,
            String role,
            String maxAgeRating,
            int tokenVersion
    ) {
        public static CachedUserAuth from(UserEntity entity) {
            return new CachedUserAuth(
                    entity.getId(),
                    entity.getUsername(),
                    entity.getRole(),
                    entity.getMaxAgeRating(),
                    entity.getTokenVersion()
            );
        }

        public boolean isAdmin() {
            return "ADMIN".equalsIgnoreCase(role);
        }
    }

    private record CacheEntry(CachedUserAuth user, long expiresAtNanos) {
    }
}
