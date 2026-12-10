package com.fnthero.manhwacloud.storage;

import java.io.IOException;
import java.nio.file.Path;

public interface StorageProvider {

    UploadResult upload(Path sourceFile, UploadMetadata metadata) throws IOException;

    void downloadTo(StorageLocation location, Path targetFile) throws IOException;

    default void downloadTo(
            StorageLocation location,
            Path targetFile,
            ProgressListener progressListener
    ) throws IOException {
        downloadTo(location, targetFile);
    }

    void delete(StorageLocation location) throws IOException;

    StorageType supportedType();

    @FunctionalInterface
    interface ProgressListener {
        void onProgress(long bytesRead, long totalBytes);

        default void onDecrypting() {
        }
    }
}
