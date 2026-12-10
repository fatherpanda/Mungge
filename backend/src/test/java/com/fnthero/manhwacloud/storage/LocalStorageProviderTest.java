package com.fnthero.manhwacloud.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class LocalStorageProviderTest {

    @TempDir
    Path tempDir;

    @Test
    void uploadsDownloadsAndDeletesArchiveSafely() throws Exception {
        Path storageRoot = tempDir.resolve("local-storage");
        LocalStorageProvider provider = new LocalStorageProvider(storageRoot);
        assertThat(provider.supportedType()).isEqualTo(StorageType.LOCAL);

        Path source = tempDir.resolve("vol01.cbz");
        byte[] payload = "local-storage-comic-bytes".getBytes();
        Files.write(source, payload);

        UploadResult result = provider.upload(source, new UploadMetadata(7L, "vol01.cbz", "sha256-dummy"));
        assertThat(result.storageType()).isEqualTo(StorageType.LOCAL);
        assertThat(result.localPath()).startsWith("lib-7/").endsWith(".cbz");
        assertThat(result.storedSize()).isEqualTo(payload.length);

        StorageLocation location = StorageLocation.local(result.localPath());
        Path downloaded = tempDir.resolve("downloaded/vol01.cbz");
        provider.downloadTo(location, downloaded);
        assertThat(Files.readAllBytes(downloaded)).isEqualTo(payload);

        provider.delete(location);
        assertThatThrownBy(() -> provider.downloadTo(location, tempDir.resolve("again.cbz")))
                .isInstanceOf(NoSuchFileException.class);
    }

    @Test
    void blocksPathTraversalOnDownloadAndDelete() {
        LocalStorageProvider provider = new LocalStorageProvider(tempDir.resolve("local-storage"));
        StorageLocation traversal = StorageLocation.local("../../etc/passwd");

        assertThatThrownBy(() -> provider.downloadTo(traversal, tempDir.resolve("out.bin")))
                .isInstanceOf(SecurityException.class);
        assertThatThrownBy(() -> provider.delete(traversal))
                .isInstanceOf(SecurityException.class);
    }
}
