package com.fnthero.manhwacloud.archive;

import com.drew.imaging.ImageProcessingException;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Iterator;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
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
    private static final int MAX_CLI_OUTPUT_BYTES = 64 * 1024;
    static final long MAX_IMAGE_PIXELS = 25_000_000L;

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
                enforcePixelLimitBeforeCli(sourceImage, sourceImage.getFileName() != null
                        ? sourceImage.getFileName().toString() : "");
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
        enforcePixelLimitBeforeCli(sourceImage, entryName);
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
        ByteArrayOutputStream outputBuffer = new ByteArrayOutputStream();
        Thread drainThread = Thread.ofVirtual().name("manhwa-" + name + "-drain").start(() -> {
            try (InputStream in = process.getInputStream()) {
                byte[] buf = new byte[8192];
                int read;
                while ((read = in.read(buf)) != -1) {
                    synchronized (outputBuffer) {
                        int remaining = MAX_CLI_OUTPUT_BYTES - outputBuffer.size();
                        if (remaining > 0) {
                            outputBuffer.write(buf, 0, Math.min(read, remaining));
                        }
                    }
                }
            } catch (IOException ignored) {
                // Process destroyed or stream closed
            }
        });
        try {
            boolean finished = process.waitFor(CWEBP_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            if (!finished) {
                process.destroyForcibly();
                joinDrainThread(drainThread);
                throw new IOException(name + " timed out after " + CWEBP_TIMEOUT_SECONDS + "s");
            }
            joinDrainThread(drainThread);
            if (process.exitValue() != 0) {
                String output;
                synchronized (outputBuffer) {
                    output = outputBuffer.toString(StandardCharsets.UTF_8);
                }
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

    private static void joinDrainThread(Thread drainThread) {
        try {
            drainThread.join(2_000L);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    public static void enforcePixelLimitBeforeCli(Path sourceImage, String entryName) throws IOException {
        Optional<PageImageDimensions> dimensions;
        try {
            byte[] imageBytes = Files.readAllBytes(sourceImage);
            String resolvedName = (entryName != null && !entryName.isBlank())
                    ? entryName
                    : (sourceImage.getFileName() != null ? sourceImage.getFileName().toString() : "");
            dimensions = PageImageDimensions.read(imageBytes, resolvedName);
        } catch (IOException | ImageProcessingException | RuntimeException e) {
            return;
        }
        if (dimensions.isEmpty()) {
            return;
        }
        int width = dimensions.get().width();
        int height = dimensions.get().height();
        if (width <= 0 || height <= 0) {
            throw new IOException("Invalid image dimensions (" + width + "x" + height + "): " + sourceImage);
        }
        long pixels = (long) width * (long) height;
        if (pixels > MAX_IMAGE_PIXELS) {
            throw new IOException("Image exceeds maximum allowed pixel count ("
                    + width + "x" + height + " = " + pixels + " > " + MAX_IMAGE_PIXELS + "): " + sourceImage);
        }
    }

    private static void validateImageDimensions(Path sourceImage) throws IOException {
        try (ImageInputStream iis = ImageIO.createImageInputStream(sourceImage.toFile())) {
            if (iis == null) {
                throw new IOException("Unable to decode image for thumbnail generation: " + sourceImage);
            }
            Iterator<ImageReader> readers = ImageIO.getImageReaders(iis);
            if (!readers.hasNext()) {
                throw new IOException("Unable to decode image for thumbnail generation: " + sourceImage);
            }
            ImageReader reader = readers.next();
            try {
                reader.setInput(iis, true, true);
                int width = reader.getWidth(0);
                int height = reader.getHeight(0);
                if (width <= 0 || height <= 0) {
                    throw new IOException("Invalid image dimensions (" + width + "x" + height + "): " + sourceImage);
                }
                long pixels = (long) width * (long) height;
                if (pixels > MAX_IMAGE_PIXELS) {
                    throw new IOException("Image exceeds maximum allowed pixel count ("
                            + width + "x" + height + " = " + pixels + " > " + MAX_IMAGE_PIXELS + "): " + sourceImage);
                }
            } finally {
                reader.dispose();
            }
        }
    }

    private static void generateWithImageIoJpeg(Path sourceImage, Path tempOutput, int maxHeight) throws IOException {
        validateImageDimensions(sourceImage);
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
            Process p = new ProcessBuilder(binary, "-version")
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                    .redirectError(ProcessBuilder.Redirect.DISCARD)
                    .start();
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
