package com.fnthero.manhwacloud.cache;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.fnthero.manhwacloud.archive.ArchiveReaderFactory;
import com.fnthero.manhwacloud.archive.ThumbnailGenerator;
import com.fnthero.manhwacloud.config.AppProperties;
import com.fnthero.manhwacloud.domain.ChapterEntity;
import com.fnthero.manhwacloud.domain.ChapterPageEntity;
import com.fnthero.manhwacloud.domain.ChapterPageRepository;
import com.fnthero.manhwacloud.domain.ChapterThumbnailBundleEntity;
import com.fnthero.manhwacloud.domain.ChapterThumbnailBundleRepository;
import com.fnthero.manhwacloud.gdrive.GDriveEncryptedStorageProvider;
import com.fnthero.manhwacloud.storage.StorageLocation;
import com.fnthero.manhwacloud.storage.StorageType;
import com.fnthero.manhwacloud.storage.UploadResult;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.zip.ZipInputStream;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PageThumbnailServiceTest {

    @TempDir
    Path tempDir;

    @Test
    void restoresFromDriveAndMergesNewPreviewsIntoTheSameFileOnRetry() throws Exception {
        ChapterCacheResolver cacheResolver = mock(ChapterCacheResolver.class);
        ChapterPageRepository pages = mock(ChapterPageRepository.class);
        ChapterThumbnailBundleRepository bundles = mock(ChapterThumbnailBundleRepository.class);
        GDriveEncryptedStorageProvider drive = mock(GDriveEncryptedStorageProvider.class);
        AppProperties props = new AppProperties(tempDir.toString(), null, null, null, null);
        PageThumbnailService service = new PageThumbnailService(cacheResolver, pages, bundles,
                mock(ArchiveReaderFactory.class), new ThumbnailGenerator("missing-cwebp-for-test"), drive, props);

        ChapterEntity chapter = new ChapterEntity();
        chapter.setId(11L);
        chapter.setLibraryId(22L);
        var remoteZip = new AtomicReference<byte[]>();
        var saved = new AtomicReference<ChapterThumbnailBundleEntity>();
        when(bundles.findById(11L)).thenAnswer(call -> Optional.ofNullable(saved.get()));
        when(bundles.saveAndFlush(any(ChapterThumbnailBundleEntity.class))).thenAnswer(call -> {
            ChapterThumbnailBundleEntity bundle = call.getArgument(0);
            saved.set(bundle);
            return bundle;
        });
        when(drive.upload(any(Path.class), any())).thenAnswer(call -> {
            remoteZip.set(Files.readAllBytes(call.getArgument(0)));
            return new UploadResult(StorageType.GDRIVE_ENC, null, "bundle-id", "bundle.enc", "key-id", remoteZip.get().length);
        });
        var location = new StorageLocation(StorageType.GDRIVE_ENC, null, "bundle-id", "bundle.enc", "key-id", null);
        doAnswer(call -> Files.write(call.getArgument(1), remoteZip.get()))
                .when(drive).downloadTo(any(StorageLocation.class), any(Path.class));
        var failUpdate = new AtomicBoolean(true);
        doAnswer(call -> {
            assertThat((StorageLocation) call.getArgument(1)).isEqualTo(location);
            if (failUpdate.getAndSet(false)) {
                throw new IOException("Drive unavailable");
            }
            remoteZip.set(Files.readAllBytes(call.getArgument(0)));
            return null;
        }).when(drive).replace(any(Path.class), any(StorageLocation.class));

        var first = page(101L, 1);
        var second = page(102L, 2);
        var source = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(180, 500, BufferedImage.TYPE_INT_RGB), "png", source);
        service.saveFromPage(first, source.toByteArray());
        byte[] firstPreview = service.readOrGenerate(first);
        assertThat(ImageIO.read(new ByteArrayInputStream(firstPreview)).getHeight()).isEqualTo(240);
        verify(pages).markThumbnailGenerated(101L);

        service.archiveBeforeEviction(chapter);
        assertThat(readEntryNames(remoteZip.get())).containsExactly("101.thumb");
        assertThat(service.readOrGenerate(first)).isEqualTo(firstPreview);
        verify(drive).downloadTo(any(StorageLocation.class), any(Path.class));

        service.saveFromPage(second, source.toByteArray());
        byte[] secondPreview = service.readOrGenerate(second);
        assertThatThrownBy(() -> service.archiveBeforeEviction(chapter)).isInstanceOf(IOException.class);
        assertThat(service.readOrGenerate(second)).isEqualTo(secondPreview);
        assertThat(readEntryNames(remoteZip.get())).containsExactly("101.thumb");

        service.archiveBeforeEviction(chapter);
        assertThat(readEntryNames(remoteZip.get())).containsExactly("101.thumb", "102.thumb");
        assertThat(service.readOrGenerate(second)).isEqualTo(secondPreview);
        verify(drive).upload(any(Path.class), any());
        verifyNoInteractions(cacheResolver);
    }

    private static ChapterPageEntity page(long id, int pageNumber) {
        var page = new ChapterPageEntity();
        page.setId(id);
        page.setChapterId(11L);
        page.setPageNumber(pageNumber);
        page.setEntryName(pageNumber + ".png");
        return page;
    }

    private static List<String> readEntryNames(byte[] bytes) throws IOException {
        List<String> names = new ArrayList<>();
        try (var zip = new ZipInputStream(new ByteArrayInputStream(bytes))) {
            for (var entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                names.add(entry.getName());
            }
        }
        return names;
    }
}
