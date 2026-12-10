package com.fnthero.manhwacloud.gdrive;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class HttpGoogleDriveClientTest {

    @TempDir
    Path tempDir;

    private HttpServer server;
    private HttpGoogleDriveClient client;

    @BeforeEach
    void setUp() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.start();
        String baseUrl = "http://127.0.0.1:" + server.getAddress().getPort() + "/drive/v3/files";
        client = new HttpGoogleDriveClient(new ObjectMapper(), baseUrl, baseUrl);
    }

    @AfterEach
    void tearDown() {
        server.stop(0);
    }

    @Test
    void streamsLargePayloadWithoutRangeOverheadAndPreservesContentLength() throws Exception {
        byte[] payload = new byte[768 * 1024 + 123];
        new SecureRandom().nextBytes(payload);
        List<String> rangeHeaders = new ArrayList<>();

        server.createContext("/drive/v3/files/file-1", exchange -> {
            rangeHeaders.add(exchange.getRequestHeaders().getFirst("Range"));
            exchange.sendResponseHeaders(200, payload.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(payload);
            }
        });

        ByteArrayOutputStream received = new ByteArrayOutputStream();
        long[] reportedTotal = {-1L};
        client.downloadStream("token-abc", "file-1", (in, totalBytes) -> {
            reportedTotal[0] = totalBytes;
            in.transferTo(received);
        });

        assertThat(reportedTotal[0]).isEqualTo(payload.length);
        assertThat(received.toByteArray()).isEqualTo(payload);
        assertThat(rangeHeaders).containsExactly((String) null);
    }

    @Test
    void downloadFileWritesExactBytesAndReportsProgress() throws Exception {
        byte[] payload = new byte[200 * 1024];
        new SecureRandom().nextBytes(payload);

        server.createContext("/drive/v3/files/file-200", exchange -> {
            exchange.sendResponseHeaders(200, payload.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(payload);
            }
        });

        Path target = tempDir.resolve("downloaded.enc");
        List<Long> progressHistory = new ArrayList<>();
        client.downloadFile("token-abc", "file-200", target, (read, total) -> progressHistory.add(read));

        assertThat(Files.readAllBytes(target)).isEqualTo(payload);
        assertThat(progressHistory).isNotEmpty();
        assertThat(progressHistory.get(progressHistory.size() - 1)).isEqualTo(payload.length);
    }

    @Test
    void replacesAnExistingFileUsingAResumablePatch() throws Exception {
        var initiation = new AtomicReference<String>();
        var uploadedBytes = new AtomicReference<byte[]>();
        server.createContext("/drive/v3/files/bundle-id", exchange -> {
            initiation.set(exchange.getRequestMethod() + " " + exchange.getRequestURI());
            exchange.getRequestBody().readAllBytes();
            exchange.getResponseHeaders().set("Location", "http://127.0.0.1:" + server.getAddress().getPort() + "/session");
            exchange.sendResponseHeaders(200, -1);
            exchange.close();
        });
        server.createContext("/session", exchange -> {
            uploadedBytes.set(exchange.getRequestBody().readAllBytes());
            byte[] response = "{\"id\":\"bundle-id\"}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders("PUT".equals(exchange.getRequestMethod()) ? 200 : 405, response.length);
            try (OutputStream output = exchange.getResponseBody()) {
                output.write(response);
            }
        });

        Path bundle = tempDir.resolve("bundle.enc");
        byte[] data = {1, 2, 3};
        Files.write(bundle, data);
        client.replaceResumable("token-abc", bundle, "bundle-id");

        assertThat(initiation.get()).isEqualTo("PATCH /drive/v3/files/bundle-id?uploadType=resumable");
        assertThat(uploadedBytes.get()).isEqualTo(data);
    }

    @Test
    void propagatesGoogleDriveApiExceptionOnNon2xxResponse() {
        String errorJson = "{\"error\":{\"errors\":[{\"reason\":\"rateLimitExceeded\"}]}}";
        byte[] errBytes = errorJson.getBytes(StandardCharsets.UTF_8);

        server.createContext("/drive/v3/files/file-err", exchange -> {
            exchange.sendResponseHeaders(403, errBytes.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(errBytes);
            }
        });

        assertThatThrownBy(() -> client.downloadStream("token-abc", "file-err", (in, total) -> {}))
                .isInstanceOf(GoogleDriveApiException.class)
                .satisfies(ex -> {
                    GoogleDriveApiException gex = (GoogleDriveApiException) ex;
                    assertThat(gex.getStatusCode()).isEqualTo(403);
                    assertThat(gex.isRetryableRateLimitOrServerError()).isTrue();
                });
    }
}
