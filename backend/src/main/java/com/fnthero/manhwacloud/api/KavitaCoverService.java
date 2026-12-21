package com.fnthero.manhwacloud.api;

import com.fnthero.manhwacloud.archive.ThumbnailGenerator;
import com.fnthero.manhwacloud.config.AppProperties;
import com.fnthero.manhwacloud.domain.ChapterRepository;
import com.fnthero.manhwacloud.domain.SeriesRepository;
import com.fnthero.manhwacloud.domain.VolumeRepository;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.UUID;
import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

@Service
public class KavitaCoverService {

    private static final int MAX_BYTES = 10 * 1024 * 1024;
    private static final int MAX_BASE64_LENGTH = ((MAX_BYTES + 2) / 3) * 4;
    private static final long MAX_PIXELS = 25_000_000L;

    private final AppProperties properties;
    private final ThumbnailGenerator thumbnails;
    private final SeriesRepository series;
    private final VolumeRepository volumes;
    private final ChapterRepository chapters;
    private final TransactionTemplate transaction;

    public KavitaCoverService(AppProperties properties, ThumbnailGenerator thumbnails,
            SeriesRepository series, VolumeRepository volumes, ChapterRepository chapters,
            PlatformTransactionManager transactionManager) {
        this.properties = properties;
        this.thumbnails = thumbnails;
        this.series = series;
        this.volumes = volumes;
        this.chapters = chapters;
        this.transaction = new TransactionTemplate(transactionManager);
    }

    public void upload(Target target, long id, String base64, boolean lockCover) {
        byte[] image = decodeImage(base64);
        uploadBytes(target, id, image, lockCover);
    }

    public void uploadBytes(Target target, long id, byte[] image, boolean lockCover) {
        if (image == null || image.length == 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Cover image is required");
        }
        if (image.length > MAX_BYTES) {
            throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "Cover exceeds 10 MiB");
        }
        validateImage(image);
        String extension = thumbnails.isCwebpAvailable() ? ".webp" : ".jpg";
        String coverPath = "kavita/" + UUID.randomUUID() + extension;
        Path file = properties.thumbnailsDir().resolve(coverPath);
        try {
            thumbnails.generateThumbnail(new ByteArrayInputStream(image), file);
        } catch (IOException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Could not process cover image", e);
        }

        try {
            transaction.executeWithoutResult(status -> applyCover(target, id, coverPath, lockCover));
        } catch (RuntimeException e) {
            try {
                Files.deleteIfExists(file);
            } catch (IOException cleanupError) {
                e.addSuppressed(cleanupError);
            }
            throw e;
        }
    }

    private void applyCover(Target target, long id, String path, boolean locked) {
        switch (target) {
            case SERIES -> {
                var entry = series.findById(id).orElseThrow(KavitaCoverService::missingTarget);
                entry.setCoverPath(path);
                entry.setCoverLocked(locked);
            }
            case VOLUME -> {
                var volume = volumes.findById(id).orElseThrow(KavitaCoverService::missingTarget);
                volume.setCoverPath(path);
                volume.setCoverLocked(locked);
            }
            case CHAPTER -> {
                var chapter = chapters.findById(id).orElseThrow(KavitaCoverService::missingTarget);
                chapter.setCoverPath(path);
                chapter.setCoverLocked(locked);
                volumes.findById(chapter.getVolumeId()).filter(volume -> !volume.isCoverLocked())
                        .ifPresent(volume -> volume.setCoverPath(path));
            }
        }
    }

    private static byte[] decodeImage(String base64) {
        if (base64 == null || base64.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Cover image is required");
        }
        if (base64.length() > MAX_BASE64_LENGTH) {
            throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "Cover exceeds 10 MiB");
        }

        byte[] image;
        try {
            image = Base64.getDecoder().decode(base64);
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid Base64 cover image");
        }
        if (image.length > MAX_BYTES) {
            throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "Cover exceeds 10 MiB");
        }
        return image;
    }

    private static void validateImage(byte[] image) {
        try (var input = new MemoryCacheImageInputStream(new ByteArrayInputStream(image))) {
            var readers = ImageIO.getImageReaders(input);
            if (!readers.hasNext()) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid cover image");
            }
            var reader = readers.next();
            try {
                reader.setInput(input, true, true);
                int width = reader.getWidth(0);
                int height = reader.getHeight(0);
                if (width <= 0 || height <= 0 || (long) width * height > MAX_PIXELS || height > 20L * width) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Cover image dimensions are too large");
                }
            } finally {
                reader.dispose();
            }
        } catch (IOException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid cover image", e);
        }
    }

    private static ResponseStatusException missingTarget() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "Cover target not found");
    }

    public enum Target { SERIES, VOLUME, CHAPTER }
}
