package com.fnthero.manhwacloud.archive;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ArchiveReaderTest {

    @TempDir
    Path tempDir;

    private final ZipArchiveReader zipReader = new ZipArchiveReader();
    private final ExternalCliArchiveReader cliReader = new ExternalCliArchiveReader();
    private final ArchiveReaderFactory factory = new ArchiveReaderFactory(List.of(zipReader, cliReader));

    @Test
    void listsImagesInNaturalOrderExtractsEntryAndReadsComicInfoXml() throws Exception {
        Path cbzPath = tempDir.resolve("test-manga.cbz");
        byte[] page1Bytes = createSamplePng(800, 1200, Color.BLUE);
        byte[] page2Bytes = createSamplePng(800, 1200, Color.GREEN);
        byte[] page10Bytes = createSamplePng(800, 1200, Color.RED);
        String comicInfoXml = "<ComicInfo><Series>슬램덩크</Series><Volume>1</Volume></ComicInfo>";

        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(cbzPath))) {
            addZipEntry(zos, "chapter/10.jpg", page10Bytes);
            addZipEntry(zos, "chapter/2.jpg", page2Bytes);
            addZipEntry(zos, "chapter/1.jpg", page1Bytes);
            addZipEntry(zos, "__MACOSX/chapter/._1.jpg", new byte[]{1, 2, 3});
            addZipEntry(zos, "ComicInfo.xml", comicInfoXml.getBytes(StandardCharsets.UTF_8));
        }

        ArchiveReader reader = factory.getReader(cbzPath);
        assertThat(reader).isInstanceOf(ZipArchiveReader.class);

        List<ArchiveEntryInfo> entries = reader.listImageEntries(cbzPath);
        assertThat(entries).extracting(ArchiveEntryInfo::entryName)
                .containsExactly("chapter/1.jpg", "chapter/2.jpg", "chapter/10.jpg");

        ByteArrayOutputStream extracted = new ByteArrayOutputStream();
        reader.extractEntry(cbzPath, "chapter/2.jpg", extracted);
        assertThat(extracted.toByteArray()).isEqualTo(page2Bytes);

        Optional<byte[]> xml = reader.readComicInfoXml(cbzPath);
        assertThat(xml).isPresent();
        assertThat(new String(xml.get(), StandardCharsets.UTF_8)).contains("슬램덩크");

        // Verify ThumbnailGenerator works (cwebp or ImageIO JPEG fallback)
        Path sourceImg = tempDir.resolve("cover.png");
        Files.write(sourceImg, page1Bytes);
        ThumbnailGenerator fallbackGenerator = new ThumbnailGenerator("non-existent-cwebp-binary");
        assertThat(fallbackGenerator.isCwebpAvailable()).isFalse();
        Path thumbPath = tempDir.resolve("thumbs/cover.jpg");
        fallbackGenerator.generateThumbnail(sourceImg, thumbPath);
        assertThat(Files.exists(thumbPath)).isTrue();
        BufferedImage thumbImg = ImageIO.read(thumbPath.toFile());
        assertThat(thumbImg.getWidth()).isEqualTo(480);
        assertThat(thumbImg.getHeight()).isEqualTo(720);
    }

    @Test
    void blocksPathTraversalEntriesInArchive() throws Exception {
        Path maliciousCbz = tempDir.resolve("evil.cbz");
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(maliciousCbz))) {
            addZipEntry(zos, "../escape.jpg", new byte[]{1, 2, 3, 4});
        }

        assertThatThrownBy(() -> zipReader.listImageEntries(maliciousCbz))
                .isInstanceOf(IOException.class)
                .hasMessageContaining("Path traversal");

        assertThatThrownBy(() -> zipReader.extractEntry(maliciousCbz, "../escape.jpg", new ByteArrayOutputStream()))
                .isInstanceOf(IOException.class)
                .hasMessageContaining("Path traversal");
    }

    @Test
    void factorySelectsExternalCliReaderForCb7AndCbrAndRejectsUnknown() {
        assertThat(factory.getReader(Path.of("sample.cb7"))).isInstanceOf(ExternalCliArchiveReader.class);
        assertThat(factory.getReader(Path.of("sample.cbr"))).isInstanceOf(ExternalCliArchiveReader.class);
        assertThatThrownBy(() -> factory.getReader(Path.of("sample.txt")))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static void addZipEntry(ZipOutputStream zos, String name, byte[] data) throws IOException {
        zos.putNextEntry(new ZipEntry(name));
        zos.write(data);
        zos.closeEntry();
    }

    private static byte[] createSamplePng(int width, int height, Color color) throws IOException {
        BufferedImage img = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setColor(color);
        g.fillRect(0, 0, width, height);
        g.dispose();
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        ImageIO.write(img, "png", baos);
        return baos.toByteArray();
    }
}
