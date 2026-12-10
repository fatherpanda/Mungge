package com.fnthero.manhwacloud.gdrive;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

public interface GoogleDriveClient {

    DriveTokenResponse exchangeAuthorizationCode(
            String clientId,
            String clientSecret,
            String redirectUri,
            String code,
            String codeVerifier
    ) throws IOException;

    DriveTokenResponse refreshAccessToken(
            String clientId,
            String clientSecret,
            String refreshToken
    ) throws IOException;

    String findOrCreateFolder(String accessToken, String folderName, String parentFolderId) throws IOException;

    List<DriveFolderItem> listFolders(String accessToken, String parentFolderId) throws IOException;

    default List<DriveFolderItem> listFilesInFolder(String accessToken, String parentFolderId) throws IOException {
        return List.of();
    }

    String uploadResumable(String accessToken, Path filePath, String remoteName, String parentFolderId) throws IOException;

    void replaceResumable(String accessToken, Path filePath, String fileId) throws IOException;

    void downloadFile(String accessToken, String fileId, Path targetFile) throws IOException;

    default void downloadFile(
            String accessToken,
            String fileId,
            Path targetFile,
            ProgressListener progressListener
    ) throws IOException {
        downloadFile(accessToken, fileId, targetFile);
    }

    @FunctionalInterface
    interface ProgressListener {
        void onProgress(long bytesRead, long totalBytes);
    }

    @FunctionalInterface
    interface StreamConsumer {
        void accept(InputStream inputStream, long contentLength) throws IOException;
    }

    default void downloadStream(
            String accessToken,
            String fileId,
            StreamConsumer consumer
    ) throws IOException {
        Path temp = Files.createTempFile("manhwa-gdrive-fallback-", ".enc");
        try {
            downloadFile(accessToken, fileId, temp);
            long size = Files.size(temp);
            try (InputStream in = Files.newInputStream(temp)) {
                consumer.accept(in, size);
            }
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    void deleteFile(String accessToken, String fileId) throws IOException;

    DriveQuotaInfo getStorageQuota(String accessToken) throws IOException;
}
