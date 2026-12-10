package com.fnthero.manhwacloud.gdrive;

public record DriveTokenResponse(
        String accessToken,
        String refreshToken,
        long expiresInSeconds
) {
}
