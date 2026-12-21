package com.fnthero.manhwacloud.api;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fnthero.manhwacloud.domain.ChapterEntity;
import com.fnthero.manhwacloud.domain.ChapterRepository;
import com.fnthero.manhwacloud.domain.ReadingProgressEntity;
import com.fnthero.manhwacloud.domain.ReadingProgressId;
import com.fnthero.manhwacloud.domain.ReadingProgressRepository;
import com.fnthero.manhwacloud.domain.SeriesRepository;
import com.fnthero.manhwacloud.domain.UserEntity;
import com.fnthero.manhwacloud.domain.UserPermission;
import com.fnthero.manhwacloud.domain.UserRepository;
import com.fnthero.manhwacloud.security.AuthController;
import com.fnthero.manhwacloud.security.AuthenticatedUser;
import com.fnthero.manhwacloud.security.ContentAccessService;
import com.fnthero.manhwacloud.security.ContentAccessService.AccessContext;
import com.fnthero.manhwacloud.security.UserPermissionService;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/**
 * KOReader Progress Sync Server (kosync) compatible endpoints.
 *
 * <p>Authentication notes:
 * <ul>
 *   <li>Standard KOReader clients send {@code x-auth-user} (username) and {@code x-auth-key}
 *       (historically {@code MD5(password)}).</li>
 *   <li>Because this server stores passwords exclusively as BCrypt hashes (never plaintext or MD5),
 *       it verifies {@code x-auth-key} against the user's per-user OPDS/API key hash
 *       ({@code users.api_key_hash}, SHA-256 hex) issued via {@code POST /api/auth/opds-key}.
 *       Users configure their username in KOReader and paste their OPDS/API key as the sync password.</li>
 *   <li>Every endpoint (except disabled {@code /users/create}) requires the {@link UserPermission#KOREADER_SYNC}
 *       permission; {@code ADMIN} accounts always satisfy this check.</li>
 * </ul>
 */
@RestController
@RequestMapping("/koreader")
public class KoReaderController {

    private static final double COMPLETION_THRESHOLD = 0.99;
    private static final String DEFAULT_DEVICE = "Mungge";
    private static final String DEFAULT_DEVICE_ID = "mungge-server";

    private final UserRepository userRepository;
    private final UserPermissionService userPermissionService;
    private final ChapterRepository chapterRepository;
    private final SeriesRepository seriesRepository;
    private final ReadingProgressRepository readingProgressRepository;
    private final ContentAccessService contentAccessService;

    public KoReaderController(
            UserRepository userRepository,
            UserPermissionService userPermissionService,
            ChapterRepository chapterRepository,
            SeriesRepository seriesRepository,
            ReadingProgressRepository readingProgressRepository,
            ContentAccessService contentAccessService
    ) {
        this.userRepository = userRepository;
        this.userPermissionService = userPermissionService;
        this.chapterRepository = chapterRepository;
        this.seriesRepository = seriesRepository;
        this.readingProgressRepository = readingProgressRepository;
        this.contentAccessService = contentAccessService;
    }

    public record ProgressSyncRequest(
            String document,
            String progress,
            Double percentage,
            String device,
            @JsonProperty("device_id") String deviceId
    ) {
    }

    /**
     * External self-registration is intentionally disabled.
     */
    @PostMapping("/users/create")
    public Map<String, String> createUser() {
        throw new ResponseStatusException(HttpStatus.FORBIDDEN, "KOReader user registration is disabled");
    }

    /**
     * Authenticates a KOReader client using {@code x-auth-user} and {@code x-auth-key} headers.
     */
    @GetMapping("/users/auth")
    public Map<String, String> auth(
            @RequestHeader(value = "x-auth-user", required = false) String username,
            @RequestHeader(value = "x-auth-key", required = false) String authKey
    ) {
        authenticate(username, authKey);
        return Map.of("authorized", "OK");
    }

    /**
     * Returns synced progress for the chapter matching {@code document}
     * ({@code koreader_hash} first, falling back to {@code original_checksum}).
     * Returns an empty JSON object {@code {}} when no chapter or progress record is found.
     */
    @GetMapping("/syncs/progress/{document}")
    @Transactional(readOnly = true)
    public Map<String, Object> getProgress(
            @PathVariable String document,
            @RequestHeader(value = "x-auth-user", required = false) String username,
            @RequestHeader(value = "x-auth-key", required = false) String authKey
    ) {
        UserEntity user = authenticate(username, authKey);
        if (document == null || document.isBlank()) {
            return Map.of();
        }
        Optional<ChapterEntity> chapterOpt = findChapterByDocument(document.trim());
        if (chapterOpt.isEmpty()) {
            return Map.of();
        }
        ChapterEntity chapter = chapterOpt.get();
        assertCanAccessChapter(user, chapter);

        Optional<ReadingProgressEntity> progressOpt =
                readingProgressRepository.findById(new ReadingProgressId(user.getId(), chapter.getId()));
        if (progressOpt.isEmpty()) {
            return Map.of();
        }
        ReadingProgressEntity progress = progressOpt.get();

        double percentage;
        if (progress.isCompleted()) {
            percentage = 1.0;
        } else if (progress.getTotalPages() > 0) {
            percentage = clampPercentage((double) progress.getCurrentPage() / progress.getTotalPages());
        } else if (chapter.getTotalPages() > 0) {
            percentage = clampPercentage((double) progress.getCurrentPage() / chapter.getTotalPages());
        } else {
            percentage = 0.0;
        }

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("document", document.trim());
        body.put("progress", String.valueOf(progress.getCurrentPage()));
        body.put("percentage", percentage);
        body.put("device", DEFAULT_DEVICE);
        body.put("device_id", DEFAULT_DEVICE_ID);
        body.put("timestamp", parseEpochSecond(progress.getLastReadAt()));
        return body;
    }

    /**
     * Stores or updates reading progress for the chapter matching {@code request.document()}
     * ({@code koreader_hash} first, falling back to {@code original_checksum}).
     * Marks the chapter completed when {@code percentage >= 0.99}.
     */
    @PutMapping("/syncs/progress")
    @Transactional
    public Map<String, Object> updateProgress(
            @RequestHeader(value = "x-auth-user", required = false) String username,
            @RequestHeader(value = "x-auth-key", required = false) String authKey,
            @RequestBody ProgressSyncRequest request
    ) {
        UserEntity user = authenticate(username, authKey);
        if (request == null || request.document() == null || request.document().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "document is required");
        }
        String document = request.document().trim();
        ChapterEntity chapter = findChapterByDocument(document)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Document not found"));
        assertCanAccessChapter(user, chapter);

        double pct = request.percentage() != null ? clampPercentage(request.percentage()) : 0.0;
        int totalPages = Math.max(0, chapter.getTotalPages());
        boolean completed = pct >= COMPLETION_THRESHOLD;

        int currentPage;
        if (completed) {
            currentPage = totalPages;
        } else if (totalPages > 0) {
            currentPage = Math.max(0, Math.min(totalPages, (int) Math.round(pct * totalPages)));
        } else {
            currentPage = parseNonNegativeInt(request.progress());
        }

        Instant now = Instant.now();
        String nowIso = now.toString();

        ReadingProgressId id = new ReadingProgressId(user.getId(), chapter.getId());
        ReadingProgressEntity progress = readingProgressRepository.findById(id)
                .orElseGet(() -> {
                    ReadingProgressEntity created = new ReadingProgressEntity();
                    created.setId(id);
                    return created;
                });
        progress.setCurrentPage(currentPage);
        progress.setTotalPages(totalPages);
        progress.setCompleted(completed);
        progress.setCompletedAt(completed ? (progress.getCompletedAt() != null ? progress.getCompletedAt() : nowIso) : null);
        progress.setLastReadAt(nowIso);
        readingProgressRepository.save(progress);

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("document", document);
        body.put("timestamp", now.getEpochSecond());
        return body;
    }

    /**
     * Validates {@code x-auth-user} / {@code x-auth-key} against the user's OPDS/API key hash
     * and enforces {@link UserPermission#KOREADER_SYNC}.
     */
    private UserEntity authenticate(String username, String authKey) {
        if (username == null || username.isBlank() || authKey == null || authKey.isBlank()) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Missing KOReader credentials");
        }
        UserEntity user = userRepository.findByUsername(username.trim())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid KOReader credentials"));

        String storedHash = user.getApiKeyHash();
        if (storedHash == null || storedHash.isBlank()) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "OPDS/API key is not configured for this user");
        }
        String candidateHash = AuthController.sha256Hex(authKey.trim());
        boolean matched = MessageDigest.isEqual(
                storedHash.getBytes(StandardCharsets.UTF_8),
                candidateHash.getBytes(StandardCharsets.UTF_8)
        );
        if (!matched) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid KOReader credentials");
        }
        userPermissionService.requirePermission(user, UserPermission.KOREADER_SYNC);
        return user;
    }

    private Optional<ChapterEntity> findChapterByDocument(String document) {
        Optional<ChapterEntity> byKoReaderHash = chapterRepository.findByKoreaderHash(document);
        if (byKoReaderHash.isPresent()) {
            return byKoReaderHash;
        }
        return chapterRepository.findFirstByOriginalChecksum(document);
    }

    private void assertCanAccessChapter(UserEntity user, ChapterEntity chapter) {
        AccessContext context = contentAccessService.resolveContext(new AuthenticatedUser(
                user.getId(), user.getUsername(), user.getRole(), user.getMaxAgeRating()));
        if (context.admin()) {
            return;
        }
        if (!context.canAccessLibrary(chapter.getLibraryId())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Access denied to this chapter");
        }
        if (chapter.getSeriesId() != null) {
            seriesRepository.findById(chapter.getSeriesId()).ifPresent(series -> {
                if (!context.canAccessSeries(series)) {
                    throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Access denied to this chapter");
                }
            });
        }
    }

    private static double clampPercentage(double value) {
        if (Double.isNaN(value) || Double.isInfinite(value)) {
            return 0.0;
        }
        return Math.max(0.0, Math.min(1.0, value));
    }

    private static int parseNonNegativeInt(String value) {
        if (value == null || value.isBlank()) {
            return 0;
        }
        try {
            return Math.max(0, Integer.parseInt(value.trim()));
        } catch (NumberFormatException ignored) {
            return 0;
        }
    }

    private static long parseEpochSecond(String isoTimestamp) {
        if (isoTimestamp == null || isoTimestamp.isBlank()) {
            return Instant.now().getEpochSecond();
        }
        try {
            return Instant.parse(isoTimestamp).getEpochSecond();
        } catch (DateTimeParseException ignored) {
            return Instant.now().getEpochSecond();
        }
    }
}
