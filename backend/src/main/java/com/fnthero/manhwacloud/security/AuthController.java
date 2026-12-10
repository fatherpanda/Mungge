package com.fnthero.manhwacloud.security;

import com.fnthero.manhwacloud.domain.UserEntity;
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
import java.util.Base64;
import java.util.HexFormat;
import java.util.Map;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/auth")
public class AuthController {

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtTokenService jwtTokenService;
    private final SecureRandom secureRandom = new SecureRandom();

    public AuthController(
            UserRepository userRepository,
            PasswordEncoder passwordEncoder,
            JwtTokenService jwtTokenService
    ) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.jwtTokenService = jwtTokenService;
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
    public ResponseEntity<UserDto> setupAdmin(
            @Valid @RequestBody AuthCredentialsRequest request,
            HttpServletRequest httpRequest,
            HttpServletResponse httpResponse
    ) {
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
        admin = userRepository.save(admin);

        issueAuthCookie(admin, httpRequest, httpResponse);
        return ResponseEntity.status(HttpStatus.CREATED).body(UserDto.from(admin));
    }

    @PostMapping("/login")
    public ResponseEntity<UserDto> login(
            @Valid @RequestBody LoginRequest request,
            HttpServletRequest httpRequest,
            HttpServletResponse httpResponse
    ) {
        UserEntity user = userRepository.findByUsername(request.username().trim())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid credentials"));

        if (!passwordEncoder.matches(request.password(), user.getPasswordHash())) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid credentials");
        }

        issueAuthCookie(user, httpRequest, httpResponse);
        return ResponseEntity.ok(UserDto.from(user));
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
        }
        clearAuthCookie(httpRequest, httpResponse);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/me")
    public UserDto me(Authentication authentication) {
        AuthenticatedUser principal = requirePrincipal(authentication);
        UserEntity user = userRepository.findById(principal.userId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "User not found"));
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

    @PostMapping("/opds-key")
    public Map<String, String> regenerateOpdsKey(Authentication authentication, HttpServletRequest request) {
        AuthenticatedUser principal = requirePrincipal(authentication);
        UserEntity user = userRepository.findById(principal.userId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "User not found"));

        byte[] raw = new byte[24];
        secureRandom.nextBytes(raw);
        String apiKey = Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
        user.setApiKeyHash(sha256Hex(apiKey));
        userRepository.save(user);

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
                .secure(isSecureRequest(request))
                .sameSite("Lax")
                .path("/")
                .maxAge(JwtTokenService.TOKEN_TTL)
                .build();
        response.addHeader(HttpHeaders.SET_COOKIE, cookie.toString());
    }

    private void clearAuthCookie(HttpServletRequest request, HttpServletResponse response) {
        ResponseCookie cookie = ResponseCookie.from(JwtTokenService.AUTH_COOKIE_NAME, "")
                .httpOnly(true)
                .secure(isSecureRequest(request))
                .sameSite("Lax")
                .path("/")
                .maxAge(0)
                .build();
        response.addHeader(HttpHeaders.SET_COOKIE, cookie.toString());
    }

    private static boolean isSecureRequest(HttpServletRequest request) {
        if (request.isSecure()) {
            return true;
        }
        String proto = request.getHeader("X-Forwarded-Proto");
        return "https".equalsIgnoreCase(proto);
    }

    private static AuthenticatedUser requirePrincipal(Authentication authentication) {
        if (authentication == null || !(authentication.getPrincipal() instanceof AuthenticatedUser principal)) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Authentication required");
        }
        return principal;
    }

    private static String sha256Hex(String value) {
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

    public record UserDto(
            long id,
            String username,
            String role,
            String maxAgeRating,
            boolean hasApiKey,
            String defaultLibraryView
    ) {
        public static UserDto from(UserEntity entity) {
            return new UserDto(
                    entity.getId(),
                    entity.getUsername(),
                    entity.getRole(),
                    entity.getMaxAgeRating(),
                    entity.getApiKeyHash() != null && !entity.getApiKeyHash().isBlank(),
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
