package com.fnthero.manhwacloud.gdrive;

import java.io.IOException;
import java.util.Locale;

/**
 * Exception representing HTTP/API errors from Google Drive API v3,
 * classifying retryable rate limits (429/5xx/403 rateLimitExceeded) and daily quota exhaustion (quotaExceeded).
 */
public class GoogleDriveApiException extends IOException {

    private final int statusCode;
    private final String errorReason;

    public GoogleDriveApiException(int statusCode, String errorReason, String message) {
        super(message);
        this.statusCode = statusCode;
        this.errorReason = errorReason != null ? errorReason : "";
    }

    public int getStatusCode() {
        return statusCode;
    }

    public String getErrorReason() {
        return errorReason;
    }

    public boolean isRetryableRateLimitOrServerError() {
        if (statusCode == 429 || (statusCode >= 500 && statusCode < 600)) {
            return true;
        }
        if (statusCode == 403) {
            String reason = errorReason.toLowerCase(Locale.ROOT);
            return reason.contains("ratelimitexceeded") || reason.contains("userratelimitexceeded");
        }
        return false;
    }

    public boolean isQuotaExceeded() {
        if (statusCode == 403) {
            String reason = errorReason.toLowerCase(Locale.ROOT);
            return reason.contains("quotaexceeded") || reason.contains("storagequotaexceeded");
        }
        return false;
    }
}
