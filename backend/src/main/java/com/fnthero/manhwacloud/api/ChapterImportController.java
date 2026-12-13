package com.fnthero.manhwacloud.api;

import com.fnthero.manhwacloud.ingest.ChapterImportService;
import com.fnthero.manhwacloud.ingest.ChapterImportService.Action;
import com.fnthero.manhwacloud.ingest.ChapterImportService.Commit;
import com.fnthero.manhwacloud.ingest.ChapterImportService.Job;
import com.fnthero.manhwacloud.ingest.ChapterImportService.Suggestion;
import com.fnthero.manhwacloud.security.AuthenticatedUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;
import java.io.IOException;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/admin/series/{seriesId}/chapter-imports")
public class ChapterImportController {

    private final ChapterImportService imports;

    public ChapterImportController(ChapterImportService imports) {
        this.imports = imports;
    }

    @PostMapping("/preview")
    public List<Suggestion> preview(@PathVariable long seriesId, @Valid @RequestBody Preview request) {
        return imports.preview(seriesId, request.filenames());
    }

    @PostMapping(path = "/{id}", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Job stage(@PathVariable long seriesId, @PathVariable UUID id, @RequestParam Action action,
            @RequestParam(required = false) Long chapterId, @RequestParam MultipartFile file,
            @AuthenticationPrincipal AuthenticatedUser user) throws IOException {
        return imports.stage(seriesId, user.userId(), id, action, chapterId, file);
    }

    @GetMapping("/{id}")
    public Job status(@PathVariable long seriesId, @PathVariable UUID id,
            @AuthenticationPrincipal AuthenticatedUser user) {
        return imports.get(seriesId, user.userId(), id);
    }

    @PostMapping("/{id}/analyze")
    public Job analyze(@PathVariable long seriesId, @PathVariable UUID id,
            @AuthenticationPrincipal AuthenticatedUser user) throws IOException {
        return imports.analyze(seriesId, user.userId(), id);
    }

    @PostMapping("/{id}/commit")
    public Job commit(@PathVariable long seriesId, @PathVariable UUID id, @RequestBody Commit request,
            @AuthenticationPrincipal AuthenticatedUser user) throws IOException {
        return imports.commit(seriesId, user.userId(), id, request);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void cancel(@PathVariable long seriesId, @PathVariable UUID id,
            @AuthenticationPrincipal AuthenticatedUser user) {
        imports.cancel(seriesId, user.userId(), id);
    }

    public record Preview(@NotEmpty @Size(max = 500) List<@NotBlank String> filenames) {}
}
