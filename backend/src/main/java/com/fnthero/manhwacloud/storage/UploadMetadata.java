package com.fnthero.manhwacloud.storage;

public record UploadMetadata(
        long libraryId,
        String originalFilename,
        String originalChecksum,
        String encryptedName,
        byte[] associatedData,
        String relativeDirPath
) {
    public UploadMetadata(long libraryId, String originalFilename, String originalChecksum) {
        this(libraryId, originalFilename, originalChecksum, null, null, null);
    }

    public UploadMetadata(
            long libraryId,
            String originalFilename,
            String originalChecksum,
            String encryptedName,
            byte[] associatedData
    ) {
        this(libraryId, originalFilename, originalChecksum, encryptedName, associatedData, null);
    }
}
