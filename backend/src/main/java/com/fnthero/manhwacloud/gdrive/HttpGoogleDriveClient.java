package com.fnthero.manhwacloud.gdrive;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Java 21 HttpClient implementation of Google Drive API v3 (OAuth2 token exchange/refresh,
 * resumable upload, streaming download, delete, folder management, and quota query).
 */
@Component
public class HttpGoogleDriveClient implements GoogleDriveClient {

    private static final String TOKEN_ENDPOINT = "https://oauth2.googleapis.com/token";
    private static final String DRIVE_FILES_ENDPOINT = "https://www.googleapis.com/drive/v3/files";
    private static final String DRIVE_UPLOAD_ENDPOINT = "https://www.googleapis.com/upload/drive/v3/files";
    private static final String DRIVE_ABOUT_ENDPOINT = "https://www.googleapis.com/drive/v3/about?fields=storageQuota";
    private static final String FOLDER_MIME_TYPE = "application/vnd.google-apps.folder";

    private static final int IO_BUFFER_SIZE = 524_288; // 512 KB

    private final HttpClient httpClient;
    private final ObjectMapper objectMapper;
    private final String driveFilesEndpoint;
    private final String driveUploadEndpoint;

    @Autowired
    public HttpGoogleDriveClient(ObjectMapper objectMapper) {
        this(objectMapper, DRIVE_FILES_ENDPOINT);
    }

    HttpGoogleDriveClient(ObjectMapper objectMapper, String driveFilesEndpoint) {
        this(objectMapper, driveFilesEndpoint, DRIVE_UPLOAD_ENDPOINT);
    }

    HttpGoogleDriveClient(ObjectMapper objectMapper, String driveFilesEndpoint, String driveUploadEndpoint) {
        this.objectMapper = objectMapper;
        this.driveFilesEndpoint = driveFilesEndpoint;
        this.driveUploadEndpoint = driveUploadEndpoint;
        this.httpClient = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofSeconds(20))
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();
    }

    @Override
    public DriveTokenResponse exchangeAuthorizationCode(
            String clientId,
            String clientSecret,
            String redirectUri,
            String code,
            String codeVerifier
    ) throws IOException {
        Map<String, String> form = new LinkedHashMap<>();
        form.put("grant_type", "authorization_code");
        form.put("client_id", clientId);
        form.put("client_secret", clientSecret);
        form.put("redirect_uri", redirectUri);
        form.put("code", code);
        if (codeVerifier != null && !codeVerifier.isBlank()) {
            form.put("code_verifier", codeVerifier);
        }

        JsonNode json = postForm(TOKEN_ENDPOINT, form);
        return new DriveTokenResponse(
                json.path("access_token").asText(),
                json.path("refresh_token").asText(null),
                json.path("expires_in").asLong(3600L)
        );
    }

    @Override
    public DriveTokenResponse refreshAccessToken(
            String clientId,
            String clientSecret,
            String refreshToken
    ) throws IOException {
        Map<String, String> form = new LinkedHashMap<>();
        form.put("grant_type", "refresh_token");
        form.put("client_id", clientId);
        form.put("client_secret", clientSecret);
        form.put("refresh_token", refreshToken);

        JsonNode json = postForm(TOKEN_ENDPOINT, form);
        return new DriveTokenResponse(
                json.path("access_token").asText(),
                refreshToken,
                json.path("expires_in").asLong(3600L)
        );
    }

    @Override
    public String findOrCreateFolder(String accessToken, String folderName, String parentFolderId) throws IOException {
        String escapedName = escapeDriveQueryValue(folderName);
        StringBuilder q = new StringBuilder();
        q.append("mimeType='").append(FOLDER_MIME_TYPE)
                .append("' and name='").append(escapedName)
                .append("' and trashed=false");
        if (parentFolderId != null && !parentFolderId.isBlank()) {
            q.append(" and '").append(escapeDriveQueryValue(parentFolderId)).append("' in parents");
        }

        String encodedQuery = URLEncoder.encode(q.toString(), StandardCharsets.UTF_8);
        URI uri = URI.create(DRIVE_FILES_ENDPOINT + "?q=" + encodedQuery + "&fields=files(id,name)&pageSize=1");

        HttpRequest listReq = HttpRequest.newBuilder(uri)
                .header("Authorization", "Bearer " + accessToken)
                .timeout(Duration.ofSeconds(30))
                .GET()
                .build();

        JsonNode listJson = sendJson(listReq);
        JsonNode files = listJson.path("files");
        if (files.isArray() && !files.isEmpty()) {
            return files.get(0).path("id").asText();
        }

        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("name", folderName);
        metadata.put("mimeType", FOLDER_MIME_TYPE);
        if (parentFolderId != null && !parentFolderId.isBlank()) {
            metadata.put("parents", List.of(parentFolderId));
        }

        HttpRequest createReq = HttpRequest.newBuilder(URI.create(DRIVE_FILES_ENDPOINT + "?fields=id"))
                .header("Authorization", "Bearer " + accessToken)
                .header("Content-Type", "application/json; charset=UTF-8")
                .timeout(Duration.ofSeconds(30))
                .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(metadata)))
                .build();

        JsonNode created = sendJson(createReq);
        return created.path("id").asText();
    }

    @Override
    public List<DriveFolderItem> listFolders(String accessToken, String parentFolderId) throws IOException {
        StringBuilder q = new StringBuilder();
        q.append("mimeType='").append(FOLDER_MIME_TYPE).append("' and trashed=false");
        if (parentFolderId != null && !parentFolderId.isBlank()) {
            String escapedParent = escapeDriveQueryValue(parentFolderId);
            q.append(" and '").append(escapedParent).append("' in parents");
        } else {
            q.append(" and 'root' in parents");
        }

        String encodedQuery = URLEncoder.encode(q.toString(), StandardCharsets.UTF_8);
        String encodedOrderBy = URLEncoder.encode("name", StandardCharsets.UTF_8);
        URI uri = URI.create(DRIVE_FILES_ENDPOINT
                + "?q=" + encodedQuery
                + "&fields=files(id,name)"
                + "&orderBy=" + encodedOrderBy
                + "&pageSize=50");

        HttpRequest listReq = HttpRequest.newBuilder(uri)
                .header("Authorization", "Bearer " + accessToken)
                .timeout(Duration.ofSeconds(30))
                .GET()
                .build();

        JsonNode listJson = sendJson(listReq);
        JsonNode files = listJson.path("files");
        List<DriveFolderItem> folders = new ArrayList<>();
        if (files.isArray()) {
            for (JsonNode file : files) {
                String id = file.path("id").asText("");
                String name = file.path("name").asText("");
                if (!id.isBlank()) {
                    folders.add(new DriveFolderItem(id, name));
                }
            }
        }
        return folders;
    }

    @Override
    public List<DriveFolderItem> listFilesInFolder(String accessToken, String parentFolderId) throws IOException {
        if (parentFolderId == null || parentFolderId.isBlank()) {
            return List.of();
        }
        String escapedParent = escapeDriveQueryValue(parentFolderId);
        String q = "mimeType!='" + FOLDER_MIME_TYPE + "' and trashed=false and '" + escapedParent + "' in parents";
        String encodedQuery = URLEncoder.encode(q, StandardCharsets.UTF_8);
        String encodedOrderBy = URLEncoder.encode("name desc", StandardCharsets.UTF_8);
        URI uri = URI.create(driveFilesEndpoint
                + "?q=" + encodedQuery
                + "&fields=files(id,name)"
                + "&orderBy=" + encodedOrderBy
                + "&pageSize=100");

        HttpRequest listReq = HttpRequest.newBuilder(uri)
                .header("Authorization", "Bearer " + accessToken)
                .timeout(Duration.ofSeconds(30))
                .GET()
                .build();

        JsonNode listJson = sendJson(listReq);
        JsonNode files = listJson.path("files");
        List<DriveFolderItem> result = new ArrayList<>();
        if (files.isArray()) {
            for (JsonNode file : files) {
                String id = file.path("id").asText("");
                String name = file.path("name").asText("");
                if (!id.isBlank()) {
                    result.add(new DriveFolderItem(id, name));
                }
            }
        }
        return result;
    }

    @Override
    public String uploadResumable(String accessToken, Path filePath, String remoteName, String parentFolderId)
            throws IOException {
        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("name", remoteName);
        if (parentFolderId != null && !parentFolderId.isBlank()) {
            metadata.put("parents", List.of(parentFolderId));
        }

        URI uri = URI.create(driveUploadEndpoint + "?uploadType=resumable");
        return transferResumable(accessToken, filePath, uri, "POST", metadata);
    }

    @Override
    public void replaceResumable(String accessToken, Path filePath, String fileId) throws IOException {
        URI uri = URI.create(driveUploadEndpoint + "/" + urlEncode(fileId) + "?uploadType=resumable");
        transferResumable(accessToken, filePath, uri, "PATCH", Map.of());
    }

    private String transferResumable(
            String accessToken, Path filePath, URI uri, String method, Map<String, Object> metadata
    ) throws IOException {
        HttpRequest initReq = HttpRequest.newBuilder(uri)
                .header("Authorization", "Bearer " + accessToken)
                .header("Content-Type", "application/json; charset=UTF-8")
                .header("X-Upload-Content-Type", "application/octet-stream")
                .header("X-Upload-Content-Length", String.valueOf(Files.size(filePath)))
                .timeout(Duration.ofSeconds(60))
                .method(method, HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(metadata)))
                .build();

        HttpResponse<String> initResp = sendString(initReq);
        ensureSuccess(initResp.statusCode(), initResp.body());

        String uploadSessionUri = initResp.headers().firstValue("Location")
                .orElseThrow(() -> new IOException("Google Drive resumable upload did not return Location header"));

        HttpRequest uploadReq = HttpRequest.newBuilder(URI.create(uploadSessionUri))
                .header("Content-Type", "application/octet-stream")
                .timeout(Duration.ofMinutes(30))
                .PUT(HttpRequest.BodyPublishers.ofFile(filePath))
                .build();

        JsonNode uploaded = sendJson(uploadReq);
        String fileId = uploaded.path("id").asText();
        if (fileId == null || fileId.isBlank()) {
            throw new IOException("Google Drive upload succeeded but returned empty file id");
        }
        return fileId;
    }

    @Override
    public void downloadFile(String accessToken, String fileId, Path targetFile) throws IOException {
        downloadFile(accessToken, fileId, targetFile, null);
    }

    @Override
    public void downloadFile(
            String accessToken,
            String fileId,
            Path targetFile,
            ProgressListener progressListener
    ) throws IOException {
        downloadStream(accessToken, fileId, (body, totalBytes) -> {
            if (targetFile.getParent() != null) {
                Files.createDirectories(targetFile.getParent());
            }
            byte[] buffer = new byte[IO_BUFFER_SIZE];
            long bytesRead = 0L;
            try (OutputStream out = new BufferedOutputStream(Files.newOutputStream(targetFile), IO_BUFFER_SIZE)) {
                int read;
                while ((read = body.read(buffer)) != -1) {
                    out.write(buffer, 0, read);
                    bytesRead += read;
                    if (progressListener != null) {
                        progressListener.onProgress(bytesRead, totalBytes);
                    }
                }
            }
        });
    }

    @Override
    public void downloadStream(
            String accessToken,
            String fileId,
            StreamConsumer consumer
    ) throws IOException {
        URI uri = URI.create(driveFilesEndpoint + "/" + urlEncode(fileId) + "?alt=media");
        HttpRequest req = HttpRequest.newBuilder(uri)
                .header("Authorization", "Bearer " + accessToken)
                .timeout(Duration.ofMinutes(30))
                .GET()
                .build();

        HttpResponse<InputStream> response;
        try {
            response = httpClient.send(req, HttpResponse.BodyHandlers.ofInputStream());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Google Drive download interrupted", e);
        }

        try (InputStream body = response.body()) {
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                String errorBody = new String(body.readAllBytes(), StandardCharsets.UTF_8);
                ensureSuccess(response.statusCode(), errorBody);
            }
            long totalBytes = response.headers().firstValueAsLong("Content-Length").orElse(-1L);
            try (BufferedInputStream bufferedBody = new BufferedInputStream(body, IO_BUFFER_SIZE)) {
                consumer.accept(bufferedBody, totalBytes);
            }
        }
    }

    @Override
    public void deleteFile(String accessToken, String fileId) throws IOException {
        URI uri = URI.create(DRIVE_FILES_ENDPOINT + "/" + urlEncode(fileId));
        HttpRequest req = HttpRequest.newBuilder(uri)
                .header("Authorization", "Bearer " + accessToken)
                .timeout(Duration.ofSeconds(30))
                .DELETE()
                .build();

        HttpResponse<String> resp = sendString(req);
        if (resp.statusCode() == 404) {
            return;
        }
        ensureSuccess(resp.statusCode(), resp.body());
    }

    @Override
    public DriveQuotaInfo getStorageQuota(String accessToken) throws IOException {
        HttpRequest req = HttpRequest.newBuilder(URI.create(DRIVE_ABOUT_ENDPOINT))
                .header("Authorization", "Bearer " + accessToken)
                .timeout(Duration.ofSeconds(30))
                .GET()
                .build();

        JsonNode json = sendJson(req).path("storageQuota");
        return new DriveQuotaInfo(
                json.path("limit").asLong(0L),
                json.path("usage").asLong(0L),
                json.path("usageInDrive").asLong(0L)
        );
    }

    private JsonNode postForm(String url, Map<String, String> form) throws IOException {
        String encodedBody = form.entrySet().stream()
                .map(e -> urlEncode(e.getKey()) + "=" + urlEncode(e.getValue()))
                .collect(Collectors.joining("&"));

        HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .timeout(Duration.ofSeconds(30))
                .POST(HttpRequest.BodyPublishers.ofString(encodedBody))
                .build();

        return sendJson(req);
    }

    private JsonNode sendJson(HttpRequest request) throws IOException {
        HttpResponse<String> resp = sendString(request);
        ensureSuccess(resp.statusCode(), resp.body());
        return objectMapper.readTree(resp.body());
    }

    private HttpResponse<String> sendString(HttpRequest request) throws IOException {
        try {
            return httpClient.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Google Drive HTTP call interrupted", e);
        }
    }

    private void ensureSuccess(int statusCode, String body) throws GoogleDriveApiException {
        if (statusCode >= 200 && statusCode < 300) {
            return;
        }
        String reason = extractErrorReason(body);
        throw new GoogleDriveApiException(
                statusCode,
                reason,
                "Google Drive API error (HTTP " + statusCode + ", reason=" + reason + "): " + body
        );
    }

    private String extractErrorReason(String body) {
        if (body == null || body.isBlank()) {
            return "";
        }
        try {
            JsonNode root = objectMapper.readTree(body);
            JsonNode errors = root.path("error").path("errors");
            if (errors.isArray() && !errors.isEmpty()) {
                return errors.get(0).path("reason").asText("");
            }
            return root.path("error").asText("");
        } catch (Exception ignored) {
            return "";
        }
    }

    static String escapeDriveQueryValue(String value) {
        if (value == null) {
            return "";
        }
        return value.replace("\\", "\\\\").replace("'", "\\'");
    }

    private static String urlEncode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }
}
