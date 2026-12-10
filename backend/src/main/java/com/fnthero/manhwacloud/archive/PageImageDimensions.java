package com.fnthero.manhwacloud.archive;

import com.drew.imaging.ImageMetadataReader;
import com.drew.imaging.ImageProcessingException;
import com.drew.metadata.Directory;
import com.drew.metadata.bmp.BmpHeaderDirectory;
import com.drew.metadata.exif.ExifIFD0Directory;
import com.drew.metadata.gif.GifHeaderDirectory;
import com.drew.metadata.jpeg.JpegDirectory;
import com.drew.metadata.png.PngDirectory;
import com.drew.metadata.webp.WebpDirectory;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

public record PageImageDimensions(int width, int height) {

    private static final Pattern AVIF_RESOLUTION = Pattern.compile("Resolution\\s*:\\s*(\\d+)x(\\d+)");
    private static final Pattern AVIF_CROP = Pattern.compile("derived crop rect:.*?W:\\s*(\\d+), H:\\s*(\\d+)");
    private static final Pattern AVIF_QUARTER_TURN = Pattern.compile("irot \\(Rotation\\)\\s*:\\s*[13]\\b");

    public static Optional<PageImageDimensions> read(byte[] image, String entryName)
            throws IOException, ImageProcessingException {
        if (entryName.toLowerCase(Locale.ROOT).endsWith(".avif")) {
            return readAvif(image);
        }

        var metadata = ImageMetadataReader.readMetadata(new ByteArrayInputStream(image));
        PageImageDimensions dimensions = null;
        for (Directory directory : metadata.getDirectories()) {
            dimensions = switch (directory) {
                case JpegDirectory jpeg -> fromTags(jpeg, JpegDirectory.TAG_IMAGE_WIDTH, JpegDirectory.TAG_IMAGE_HEIGHT);
                case PngDirectory png -> fromTags(png, PngDirectory.TAG_IMAGE_WIDTH, PngDirectory.TAG_IMAGE_HEIGHT);
                case WebpDirectory webp -> fromTags(webp, WebpDirectory.TAG_IMAGE_WIDTH, WebpDirectory.TAG_IMAGE_HEIGHT);
                case GifHeaderDirectory gif -> fromTags(gif, GifHeaderDirectory.TAG_IMAGE_WIDTH, GifHeaderDirectory.TAG_IMAGE_HEIGHT);
                case BmpHeaderDirectory bmp -> fromTags(bmp, BmpHeaderDirectory.TAG_IMAGE_WIDTH, BmpHeaderDirectory.TAG_IMAGE_HEIGHT);
                default -> null;
            };
            if (dimensions != null) {
                break;
            }
        }

        var exif = metadata.getFirstDirectoryOfType(ExifIFD0Directory.class);
        Integer orientation = exif == null ? null : exif.getInteger(ExifIFD0Directory.TAG_ORIENTATION);
        boolean quarterTurn = orientation != null && orientation >= 5 && orientation <= 8;
        return Optional.ofNullable(dimensions).map(size -> size.rotateIf(quarterTurn));
    }

    private static PageImageDimensions fromTags(Directory directory, int widthTag, int heightTag) {
        Integer width = directory.getInteger(widthTag);
        Integer height = directory.getInteger(heightTag);
        // A top-down BMP stores its height as a negative integer.
        return width != null && width > 0 && height != null && Math.abs(height) > 0
                ? new PageImageDimensions(width, Math.abs(height)) : null;
    }

    private static Optional<PageImageDimensions> readAvif(byte[] image) throws IOException {
        Path source = Files.createTempFile("manhwa-page-size-", ".avif");
        try {
            Files.write(source, image);
            // Use the same AVIF decoder shipped with page previews for primary-image dimensions.
            Process process = new ProcessBuilder("avifdec", "--info", "--index", "0", "-j", "1", source.toString())
                    .redirectErrorStream(true)
                    .start();
            try {
                if (!process.waitFor(10, TimeUnit.SECONDS) || process.exitValue() != 0) {
                    return Optional.empty();
                }
                String info = new String(process.getInputStream().readNBytes(8192), java.nio.charset.StandardCharsets.UTF_8);
                var size = AVIF_CROP.matcher(info);
                if (!size.find()) {
                    size = AVIF_RESOLUTION.matcher(info);
                    if (!size.find()) {
                        return Optional.empty();
                    }
                }
                return Optional.of(new PageImageDimensions(Integer.parseInt(size.group(1)), Integer.parseInt(size.group(2)))
                        .rotateIf(AVIF_QUARTER_TURN.matcher(info).find()));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return Optional.empty();
            } finally {
                if (process.isAlive()) {
                    process.destroyForcibly();
                }
            }
        } finally {
            Files.deleteIfExists(source);
        }
    }

    private PageImageDimensions rotateIf(boolean quarterTurn) {
        return quarterTurn ? new PageImageDimensions(height, width) : this;
    }
}
