package com.fnthero.manhwacloud.api;

import com.fnthero.manhwacloud.cache.ChapterCacheResolver;
import com.fnthero.manhwacloud.domain.ChapterEntity;
import com.fnthero.manhwacloud.domain.ChapterRepository;
import com.fnthero.manhwacloud.domain.UserPermission;
import com.fnthero.manhwacloud.security.ContentAccessService;
import com.fnthero.manhwacloud.security.UserPermissionService;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Locale;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
public class ChapterDownloadController {

    private final ChapterCacheResolver cache;
    private final ChapterRepository chapters;
    private final ContentAccessService access;
    private final UserPermissionService permissions;

    public ChapterDownloadController(
            ChapterCacheResolver cache,
            ChapterRepository chapters,
            ContentAccessService access,
            UserPermissionService permissions
    ) {
        this.cache = cache;
        this.chapters = chapters;
        this.access = access;
        this.permissions = permissions;
    }

    @GetMapping("/api/chapters/{id}/download")
    public void download(@PathVariable long id, Authentication authentication, HttpServletResponse response) throws IOException {
        permissions.requirePermission(authentication, UserPermission.FILE_DOWNLOAD);
        write(access.requireAccessibleChapter(authentication, id).getId(), response);
    }

    void write(long id, HttpServletResponse response) throws IOException {
        cache.withCachedChapter(id, path -> {
            ChapterEntity chapter = chapters.findById(id)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Chapter not found"));
            response.setContentType(mediaType(chapter));
            response.setContentLengthLong(Files.size(path));
            response.setHeader(HttpHeaders.CACHE_CONTROL, "private, no-store");
            response.setHeader(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                    .filename(chapter.getOriginalFilename(), StandardCharsets.UTF_8).build().toString());
            Files.copy(path, response.getOutputStream());
            return null;
        });
    }

    static String mediaType(ChapterEntity chapter) {
        return switch (chapter.getFileFormat().toUpperCase(Locale.ROOT)) {
            case "CBZ" -> "application/vnd.comicbook+zip";
            case "CBR" -> "application/vnd.comicbook-rar";
            case "CB7" -> "application/x-7z-compressed";
            default -> "application/octet-stream";
        };
    }
}
