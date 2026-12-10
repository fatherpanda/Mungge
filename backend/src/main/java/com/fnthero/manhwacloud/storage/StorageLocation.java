package com.fnthero.manhwacloud.storage;

public record StorageLocation(
        StorageType storageType,
        String localPath,
        String gdriveFileId,
        String encryptedName,
        String keyId,
        byte[] associatedData
) {
    public static StorageLocation local(String localPath) {
        return new StorageLocation(StorageType.LOCAL, localPath, null, null, null, null);
    }
}
