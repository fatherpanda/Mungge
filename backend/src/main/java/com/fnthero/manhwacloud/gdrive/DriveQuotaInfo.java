package com.fnthero.manhwacloud.gdrive;

public record DriveQuotaInfo(
        long limitBytes,
        long usageBytes,
        long usageInDriveBytes
) {
}
