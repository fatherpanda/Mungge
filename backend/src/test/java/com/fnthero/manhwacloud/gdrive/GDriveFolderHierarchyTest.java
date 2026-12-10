package com.fnthero.manhwacloud.gdrive;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fnthero.manhwacloud.config.DataDirectoryInitializer;
import com.fnthero.manhwacloud.crypto.StreamingCryptoService;
import com.fnthero.manhwacloud.domain.GDriveFolderEntity;
import com.fnthero.manhwacloud.domain.GDriveFolderRepository;
import com.fnthero.manhwacloud.domain.LibraryEntity;
import com.fnthero.manhwacloud.domain.LibraryRepository;
import com.fnthero.manhwacloud.domain.OAuthTokenEntity;
import com.fnthero.manhwacloud.storage.UploadMetadata;
import com.fnthero.manhwacloud.storage.UploadResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@SpringBootTest
@ActiveProfiles("test")
class GDriveFolderHierarchyTest {

    @TempDir
    static Path tempDataDir;

    @DynamicPropertySource
    static void registerProperties(DynamicPropertyRegistry registry) {
        DataDirectoryInitializer.ensureDirectories(tempDataDir);
        registry.add("manhwa.data-dir", () -> tempDataDir.toAbsolutePath().toString());
    }

    @Autowired
    private StreamingCryptoService cryptoService;

    @Autowired
    private GDriveFolderRepository gdriveFolderRepository;

    @Autowired
    private LibraryRepository libraryRepository;

    @Test
    void cachesFolderHierarchyPerDirectoryAndDistributesDistinctSubfoldersWithObfuscatedNames() throws Exception {
        LibraryEntity lib = new LibraryEntity();
        lib.setName("FolderHierarchyLib-" + System.nanoTime());
        lib.setType("MANGA");
        lib.setGroupingMode("AUTO_SERIES");
        lib.setDefaultStorageType("GDRIVE_ENC");
        lib = libraryRepository.save(lib);

        GoogleDriveClient driveClient = mock(GoogleDriveClient.class);
        GoogleDriveOAuthService oauthService = mock(GoogleDriveOAuthService.class);

        OAuthTokenEntity tokenMeta = new OAuthTokenEntity();
        tokenMeta.setRootFolderId("root-drive-folder");
        when(oauthService.getStoredTokenMetadata()).thenReturn(Optional.of(tokenMeta));
        when(oauthService.getValidAccessToken()).thenReturn("access-token");

        AtomicInteger folderSeq = new AtomicInteger(1);
        List<String> createdFolderNames = new ArrayList<>();
        when(driveClient.findOrCreateFolder(anyString(), anyString(), anyString()))
                .thenAnswer(inv -> {
                    String folderName = inv.getArgument(1);
                    createdFolderNames.add(folderName);
                    return "gd-folder-" + folderSeq.getAndIncrement();
                });

        AtomicInteger fileSeq = new AtomicInteger(1);
        List<String> uploadTargetFolders = new ArrayList<>();
        when(driveClient.uploadResumable(anyString(), any(Path.class), anyString(), anyString()))
                .thenAnswer(inv -> {
                    uploadTargetFolders.add(inv.getArgument(3));
                    return "gd-file-" + fileSeq.getAndIncrement();
                });

        GDriveEncryptedStorageProvider provider = new GDriveEncryptedStorageProvider(
                driveClient,
                oauthService,
                cryptoService,
                gdriveFolderRepository,
                2,
                2,
                1L
        );

        Path file1 = tempDataDir.resolve("src1.cbz");
        Path file2 = tempDataDir.resolve("src2.cbz");
        Path file3 = tempDataDir.resolve("src3.cbz");
        Files.writeString(file1, "payload-1");
        Files.writeString(file2, "payload-2");
        Files.writeString(file3, "payload-3");

        // 1) Upload two files into the same relative directory ("작가A/슬램덩크")
        UploadResult r1 = provider.upload(
                file1,
                new UploadMetadata(lib.getId(), "01.cbz", "chk1", null, null, "작가A/슬램덩크")
        );
        UploadResult r2 = provider.upload(
                file2,
                new UploadMetadata(lib.getId(), "02.cbz", "chk2", null, null, "작가A/슬램덩크")
        );

        assertThat(r1.gdriveFileId()).isEqualTo("gd-file-1");
        assertThat(r2.gdriveFileId()).isEqualTo("gd-file-2");
        // Both files must land in the exact same cached leaf folder ID
        assertThat(uploadTargetFolders.get(0)).isEqualTo(uploadTargetFolders.get(1));
        // Only 3 folders created: __LIB__, 작가A, 작가A/슬램덩크 (second upload hits DB cache)
        verify(driveClient, times(3)).findOrCreateFolder(anyString(), anyString(), anyString());

        // 2) Upload third file into a different directory ("작가B/원피스")
        UploadResult r3 = provider.upload(
                file3,
                new UploadMetadata(lib.getId(), "01.cbz", "chk3", null, null, "작가B/원피스")
        );
        assertThat(r3.gdriveFileId()).isEqualTo("gd-file-3");
        // Different folder ID from the first two files
        assertThat(uploadTargetFolders.get(2)).isNotEqualTo(uploadTargetFolders.get(0));
        // __LIB__ is reused from cache; only 작가B and 작가B/원피스 are newly created (3 + 2 = 5)
        verify(driveClient, times(5)).findOrCreateFolder(anyString(), anyString(), anyString());

        // Encrypted folder names must be 20-char lowercase hex and never expose plaintext names
        assertThat(createdFolderNames).hasSize(5);
        assertThat(createdFolderNames).allSatisfy(name -> {
            assertThat(name).matches("^[0-9a-f]{20}$");
            assertThat(name).doesNotContain("작가A", "슬램덩크", "작가B", "원피스");
        });
        assertThat(createdFolderNames).doesNotHaveDuplicates();

        Optional<GDriveFolderEntity> cachedLeaf = gdriveFolderRepository
                .findByRootFolderIdAndLibraryIdAndRelativeDirPath("root-drive-folder", lib.getId(), "작가A/슬램덩크");
        assertThat(cachedLeaf).isPresent();
        assertThat(cachedLeaf.get().getGdriveFolderId()).isEqualTo(uploadTargetFolders.get(0));
    }
}
