package com.fnthero.manhwacloud.archive;

import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import javax.imageio.ImageIO;
import org.springframework.stereotype.Component;

/**
 * Generates cover thumbnails (width 480px) using `cwebp -q 80 -resize 480 0` when installed,
 * with an automatic ImageIO JPEG fallback for local development environments without `cwebp`.
 * Always commits output atomically via temporary file + ATOMIC_MOVE.
 */
@Component
public class ThumbnailGenerator {

    private static final int TARGET_WIDTH = 480;
    private static final int PAGE_PREVIEW_HEIGHT = 240;
    private static final int CWEBP_QUALITY = 80;
    private static final long CWEBP_TIMEOUT_SECONDS = 30L;

    private final String cwebpBinary;
    private final boolean cwebpAvailable;

    public ThumbnailGenerator() {
        this("cwebp");
    }

    public ThumbnailGenerator(String cwebpBinary) {
        this.cwebpBinary = cwebpBinary;
        this.cwebpAvailable = detectCwebp(cwebpBinary);
    }

    public boolean isCwebpAvailable() {
        return cwebpAvailable;
    }

    public Path generateThumbnail(Path sourceImage, Path targetFile) throws IOException {
        return generateThumbnail(sourceImage, targetFile, 0);
    }

    private Path generateThumbnail(Path sourceImage, Path targetFile, int maxHeight) throws IOException {
        Path normalizedTarget = targetFile.toAbsolutePath().normalize();
        if (normalizedTarget.getParent() != null) {
            Files.createDirectories(normalizedTarget.getParent());
        }
        Path tempOutput = normalizedTarget.resolveSibling(
                "." + normalizedTarget.getFileName() + "." + UUID.randomUUID() + ".tmp"
        );

        boolean moved = false;
        try {
            if (cwebpAvailable) {
                try {
                    runCwebp(sourceImage, tempOutput, maxHeight);
                } catch (IOException e) {
                    if (maxHeight == 0 || Thread.currentThread().isInterrupted()) {
                        throw e;
                    }
                    generateWithImageIoJpeg(sourceImage, tempOutput, maxHeight);
                }
            } else {
                generateWithImageIoJpeg(sourceImage, tempOutput, maxHeight);
            }
            atomicMove(tempOutput, normalizedTarget);
            moved = true;
            return normalizedTarget;
        } finally {
            if (!moved) {
                Files.deleteIfExists(tempOutput);
            }
        }
    }

    public Path generateThumbnail(InputStream imageStream, Path targetFile) throws IOException {
        return generateThumbnail(imageStream, targetFile, 0);
    }

    public Path generatePagePreview(Path sourceImage, Path targetFile, String entryName) throws IOException {
        if (!entryName.toLowerCase(Locale.ROOT).endsWith(".avif")) {
            return generateThumbnail(sourceImage, targetFile, PAGE_PREVIEW_HEIGHT);
        }
        Path decoded = Files.createTempFile("manhwa-avif-preview-", ".png");
        try {
            runImageCommand(new ProcessBuilder("avifdec", "-j", "1", sourceImage.toString(), decoded.toString()),
                    "avifdec");
            return generateThumbnail(decoded, targetFile, PAGE_PREVIEW_HEIGHT);
        } finally {
            Files.deleteIfExists(decoded);
        }
    }

    private Path generateThumbnail(InputStream imageStream, Path targetFile, int maxHeight) throws IOException {
        Path tempInput = Files.createTempFile("manhwa-thumb-src-", ".img");
        try {
            Files.copy(imageStream, tempInput, StandardCopyOption.REPLACE_EXISTING);
            return generateThumbnail(tempInput, targetFile, maxHeight);
        } finally {
            Files.deleteIfExists(tempInput);
        }
    }

    private void runCwebp(Path sourceImage, Path tempOutput, int maxHeight) throws IOException {
        ProcessBuilder pb = new ProcessBuilder(
                cwebpBinary,
                "-q", String.valueOf(CWEBP_QUALITY),
                "-resize", maxHeight == 0 ? String.valueOf(TARGET_WIDTH) : "0", String.valueOf(maxHeight),
                "-quiet",
                "-o",
                tempOutput.toAbsolutePath().normalize().toString(),
                "--",
                sourceImage.toAbsolutePath().normalize().toString()
        );
        runImageCommand(pb, "cwebp");
    }

    private static void runImageCommand(ProcessBuilder command, String name) throws IOException {
        Process process = command.redirectErrorStream(true).start();
        try {
            boolean finished = process.waitFor(CWEBP_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            if (!finished) {
                throw new IOException(name + " timed out after " + CWEBP_TIMEOUT_SECONDS + "s");
            }
            if (process.exitValue() != 0) {
                String output = new String(process.getInputStream().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
                throw new IOException(name + " failed with exit code " + process.exitValue() + ": " + output.trim());
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException(name + " interrupted", e);
        } finally {
            if (process.isAlive()) {
                process.destroyForcibly();
            }
        }
    }

    private static void generateWithImageIoJpeg(Path sourceImage, Path tempOutput, int maxHeight) throws IOException {
        BufferedImage original = ImageIO.read(sourceImage.toFile());
        if (original == null) {
            throw new IOException("Unable to decode image for thumbnail generation: " + sourceImage);
        }

        int srcWidth = original.getWidth();
        int srcHeight = original.getHeight();
        double scale = Math.min(1.0, (double) TARGET_WIDTH / srcWidth);
        if (maxHeight > 0) {
            scale = Math.min(scale, (double) maxHeight / srcHeight);
        }
        int dstWidth = Math.max(1, (int) Math.round(srcWidth * scale));
        int dstHeight = Math.max(1, (int) Math.round(srcHeight * scale));

        BufferedImage resized = new BufferedImage(dstWidth, dstHeight, BufferedImage.TYPE_INT_RGB);
        Graphics2D g2d = resized.createGraphics();
        try {
            g2d.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            g2d.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
            g2d.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2d.drawImage(original, 0, 0, dstWidth, dstHeight, null);
        } finally {
            g2d.dispose();
        }

        if (!ImageIO.write(resized, "jpg", tempOutput.toFile())) {
            throw new IOException("ImageIO JPEG writer is not available");
        }
    }

    private static boolean detectCwebp(String binary) {
        try {
            Process p = new ProcessBuilder(binary, "-version").redirectErrorStream(true).start();
            boolean finished = p.waitFor(5, TimeUnit.SECONDS);
            if (!finished) {
                p.destroyForcibly();
                return false;
            }
            return p.exitValue() == 0;
        } catch (IOException | InterruptedException e) {
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            return false;
        }
    }

    private static void atomicMove(Path source, Path target) throws IOException {
        try {
            Files.move(source, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(source, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }
}
