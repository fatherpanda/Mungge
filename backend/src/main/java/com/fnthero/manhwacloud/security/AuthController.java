package com.fnthero.manhwacloud.security;

import com.fnthero.manhwacloud.domain.UserEntity;
import com.fnthero.manhwacloud.domain.UserPermission;
import com.fnthero.manhwacloud.domain.UserRepository;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Base64;
import java.util.Deque;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/auth")
public class AuthController {

    private static final int MAX_LOGIN_ATTEMPTS_PER_WINDOW = 15;
    private static final Duration LOGIN_RATE_LIMIT_WINDOW = Duration.ofMinutes(1);
    private static final int MAX_TRACKED_LOGIN_KEYS = 2048;

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtTokenService jwtTokenService;
    private final UserAuthCache userAuthCache;
    private final UserPermissionService userPermissionService;
    private final SecureRandom secureRandom = new SecureRandom();
    private final Object setupLock = new Object();
    private final ConcurrentHashMap<String, Deque<Instant>> loginAttempts = new ConcurrentHashMap<>();

    public AuthController(
            UserRepository userRepository,
            PasswordEncoder passwordEncoder,
            JwtTokenService jwtTokenService,
            UserAuthCache userAuthCache,
            UserPermissionService userPermissionService
    ) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.jwtTokenService = jwtTokenService;
        this.userAuthCache = userAuthCache;
        this.userPermissionService = userPermissionService;
    }

    @GetMapping("/status")
    public AuthStatusResponse status(Authentication authentication) {
        boolean setupRequired = userRepository.countByRole("ADMIN") == 0;
        if (authentication != null && authentication.getPrincipal() instanceof AuthenticatedUser principal) {
            UserDto userDto = userRepository.findById(principal.userId())
                    .map(UserDto::from)
                    .orElse(null);
            return new AuthStatusResponse(setupRequired, userDto != null, userDto);
        }
        return new AuthStatusResponse(setupRequired, false, null);
    }

    @PostMapping("/setup")
    @Transactional
    public ResponseEntity<UserDto> setupAdmin(
            @Valid @RequestBody AuthCredentialsRequest request,
            HttpServletRequest httpRequest,
            HttpServletResponse httpResponse
    ) {
        synchronized (setupLock) {
            if (userRepository.countByRole("ADMIN") > 0) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Initial admin setup is already completed");
            }
            if (userRepository.findByUsername(request.username().trim()).isPresent()) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Username already exists");
            }

            UserEntity admin = new UserEntity();
            admin.setUsername(request.username().trim());
            admin.setPasswordHash(passwordEncoder.encode(request.password()));
            admin.setRole("ADMIN");
            admin.setMaxAgeRating("ADULT");
            admin.setTokenVersion(0);
            admin = userRepository.saveAndFlush(admin);

            issueAuthCookie(admin, httpRequest, httpResponse);
            return ResponseEntity.status(HttpStatus.CREATED).body(UserDto.from(admin));
        }
    }

    @PostMapping("/login")
    public ResponseEntity<UserDto> login(
            @Valid @RequestBody LoginRequest request,
            HttpServletRequest httpRequest,
            HttpServletResponse httpResponse
    ) {
        String username = request.username().trim();
        checkLoginRateLimit(httpRequest, username);

        UserEntity user = userRepository.findByUsername(username)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid credentials"));

        if (!passwordEncoder.matches(request.password(), user.getPasswordHash())) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid credentials");
        }

        issueAuthCookie(user, httpRequest, httpResponse);
        return ResponseEntity.ok(UserDto.from(user));
    }

    public void resetLoginRateLimiter() {
        loginAttempts.clear();
    }

    private void checkLoginRateLimit(HttpServletRequest httpRequest, String username) {
        Instant now = Instant.now();
        Instant cutoff = now.minus(LOGIN_RATE_LIMIT_WINDOW);
        if (loginAttempts.size() > MAX_TRACKED_LOGIN_KEYS) {
            pruneExpiredLoginAttempts(cutoff);
        }

        String clientIp = httpRequest != null && httpRequest.getRemoteAddr() != null
                ? httpRequest.getRemoteAddr()
                : "unknown";
        String key = clientIp + "|" + username.toLowerCase(Locale.ROOT);
        Deque<Instant> timestamps = loginAttempts.computeIfAbsent(key, ignored -> new ArrayDeque<>());
        synchronized (timestamps) {
            while (!timestamps.isEmpty() && timestamps.peekFirst().isBefore(cutoff)) {
                timestamps.pollFirst();
            }
            if (timestamps.size() >= MAX_LOGIN_ATTEMPTS_PER_WINDOW) {
                throw new ResponseStatusException(
                        HttpStatus.TOO_MANY_REQUESTS,
                        "로그인 시도가 너무 많습니다. 잠시 후 다시 시도해주세요."
                );
            }
            timestamps.addLast(now);
        }
    }

    private void pruneExpiredLoginAttempts(Instant cutoff) {
        loginAttempts.entrySet().removeIf(entry -> {
            Deque<Instant> timestamps = entry.getValue();
            synchronized (timestamps) {
                while (!timestamps.isEmpty() && timestamps.peekFirst().isBefore(cutoff)) {
                    timestamps.pollFirst();
                }
                return timestamps.isEmpty();
            }
        });
    }

    @PostMapping("/logout")
    public ResponseEntity<Void> logout(
            Authentication authentication,
            HttpServletRequest httpRequest,
            HttpServletResponse httpResponse
    ) {
        if (authentication != null && authentication.getPrincipal() instanceof AuthenticatedUser principal) {
            userRepository.findById(principal.userId()).ifPresent(user -> {
                user.setTokenVersion(user.getTokenVersion() + 1);
                userRepository.save(user);
            });
            userAuthCache.invalidate(principal.userId());
        }
        clearAuthCookie(httpRequest, httpResponse);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/me")
    public UserDto me(Authentication authentication) {
        AuthenticatedUser principal = requirePrincipal(authentication);
        UserEntity user = userRepository.findById(principal.userId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "User not found"));
        userPermissionService.requirePermission(user, UserPermission.CHANGE_PASSWORD);
        return UserDto.from(user);
    }

    @PutMapping("/me/default-library-view")
    public ResponseEntity<Void> updateDefaultLibraryView(
            Authentication authentication,
            @Valid @RequestBody DefaultLibraryViewRequest request
    ) {
        AuthenticatedUser principal = requirePrincipal(authentication);
        if (userRepository.updateDefaultLibraryView(principal.userId(), request.defaultLibraryView()) == 0) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "User not found");
        }
        return ResponseEntity.noContent().build();
    }

    @PutMapping("/password")
    @Transactional
    public Map<String, String> changePassword(
            Authentication authentication,
            @Valid @RequestBody ChangePasswordRequest request,
            HttpServletRequest httpRequest,
            HttpServletResponse httpResponse
    ) {
        AuthenticatedUser principal = requirePrincipal(authentication);
        UserEntity user = userRepository.findById(principal.userId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "User not found"));
        userPermissionService.requirePermission(user, UserPermission.CHANGE_PASSWORD);

        if (!passwordEncoder.matches(request.currentPassword(), user.getPasswordHash())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "현재 비밀번호가 올바르지 않습니다.");
        }
        if (request.newPassword() == null || request.newPassword().length() < 6) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "비밀번호는 6자 이상이어야 합니다.");
        }

        user.setPasswordHash(passwordEncoder.encode(request.newPassword()));
        user.setTokenVersion(user.getTokenVersion() + 1);
        user = userRepository.save(user);
        userAuthCache.invalidate(user.getId());
        issueAuthCookie(user, httpRequest, httpResponse);
        return Map.of("message", "Password updated");
    }

    public enum ReaderService { OPDS, MIHON, KOREADER }

    private void changeKey(Authentication authentication, ReaderService service, String hash) {
        AuthenticatedUser user = requirePrincipal(authentication);
        userPermissionService.requirePermission(user, UserPermission.CHANGE_PASSWORD);
        switch (service) {
            case OPDS -> userRepository.setOpdsKey(user.userId(), hash);
            case MIHON -> userRepository.setMihonKey(user.userId(), hash);
            case KOREADER -> userRepository.setKoreaderKey(user.userId(), hash);
        }
    }

    @DeleteMapping("/keys/{service}")
    public ResponseEntity<Void> revokeKey(@PathVariable ReaderService service, Authentication authentication) {
        changeKey(authentication, service, null);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/keys/{service}")
    public Map<String, String> issueKey(@PathVariable ReaderService service, Authentication authentication) {
        byte[] raw = new byte[24];
        secureRandom.nextBytes(raw);
        String apiKey = Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
        changeKey(authentication, service, sha256Hex(apiKey));
        return Map.of("apiKey", apiKey);
    }

    @PostMapping("/opds-key")
    public Map<String, String> regenerateOpdsKey(Authentication authentication, HttpServletRequest request) {
        String apiKey = issueKey(ReaderService.OPDS, authentication).get("apiKey");
        String baseUrl = request.getScheme() + "://" + request.getServerName()
                + ((request.getServerPort() == 80 || request.getServerPort() == 443) ? "" : ":" + request.getServerPort());
        return Map.of(
                "apiKey", apiKey,
                "opdsUrl", baseUrl + "/opds/" + apiKey
        );
    }

    private void issueAuthCookie(UserEntity user, HttpServletRequest request, HttpServletResponse response) {
        String token = jwtTokenService.createToken(user);
        ResponseCookie cookie = ResponseCookie.from(JwtTokenService.AUTH_COOKIE_NAME, token)
                .httpOnly(true)
                .secure(request.isSecure())
                .sameSite("Lax")
                .path("/")
                .maxAge(JwtTokenService.TOKEN_TTL)
                .build();
        response.addHeader(HttpHeaders.SET_COOKIE, cookie.toString());
    }

    private void clearAuthCookie(HttpServletRequest request, HttpServletResponse response) {
        ResponseCookie cookie = ResponseCookie.from(JwtTokenService.AUTH_COOKIE_NAME, "")
                .httpOnly(true)
                .secure(request.isSecure())
                .sameSite("Lax")
                .path("/")
                .maxAge(0)
                .build();
        response.addHeader(HttpHeaders.SET_COOKIE, cookie.toString());
    }

    private static AuthenticatedUser requirePrincipal(Authentication authentication) {
        if (authentication == null || !(authentication.getPrincipal() instanceof AuthenticatedUser principal)) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Authentication required");
        }
        return principal;
    }

    public static String sha256Hex(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    public record LoginRequest(
            @NotBlank @Size(max = 64) String username,
            @NotBlank @Size(max = 128) String password
    ) {
    }

    public record AuthCredentialsRequest(
            @NotBlank @Size(min = 2, max = 64) String username,
            @NotBlank @Size(min = 6, max = 128) String password
    ) {
    }

    public record DefaultLibraryViewRequest(@NotBlank @Pattern(regexp = "grid|list") String defaultLibraryView) {
    }

    public record ChangePasswordRequest(
            @NotBlank @Size(max = 128) String currentPassword,
            @NotBlank @Size(min = 6, max = 128) String newPassword
    ) {
    }

    public record UserDto(
            long id,
            String username,
            String role,
            String maxAgeRating,
            String libraryAccessMode,
            boolean hasApiKey,
            boolean hasMihonKey,
            boolean hasKoreaderKey,
            boolean sharedLegacyKey,
            String opdsUrlLastUsed,
            String defaultLibraryView
    ) {
        public static UserDto from(UserEntity entity) {
            String opds = entity.getApiKeyHash();
            String mihon = entity.getMihonKeyHash();
            String koreader = entity.getKoreaderKeyHash();
            boolean shared = (opds != null && (opds.equals(mihon) || opds.equals(koreader)))
                    || (mihon != null && mihon.equals(koreader));
            return new UserDto(
                    entity.getId(),
                    entity.getUsername(),
                    entity.getRole(),
                    entity.getMaxAgeRating(),
                    entity.getLibraryAccessMode(),
                    opds != null && !opds.isBlank(),
                    mihon != null,
                    koreader != null,
                    shared,
                    entity.getOpdsUrlLastUsed(),
                    entity.getDefaultLibraryView()
            );
        }
    }

    public record AuthStatusResponse(
            boolean setupRequired,
            boolean authenticated,
            UserDto user
    ) {
    }
}
