package com.fnthero.manhwacloud.storage;

public record UploadResult(
        StorageType storageType,
        String localPath,
        String gdriveFileId,
        String encryptedName,
        String keyId,
        long storedSize
) {
}
