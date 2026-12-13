package com.fnthero.manhwacloud.config;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.autoconfigure.web.embedded.EmbeddedWebServerFactoryCustomizerAutoConfiguration;
import org.springframework.boot.autoconfigure.web.servlet.DispatcherServletAutoConfiguration;
import org.springframework.boot.autoconfigure.web.servlet.ServletWebServerFactoryAutoConfiguration;
import org.springframework.boot.autoconfigure.web.servlet.WebMvcAutoConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.web.servlet.context.ServletWebServerApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

class TrustedProxyTest {

    @Test
    void directConnectionsUseThePeerAddressAndSchemeByDefault() throws Exception {
        assertThat(observeRequest())
                .isEqualTo("127.0.0.1 http 127.0.0.1");
    }

    @Test
    void configuredProxySuppliesTheClientAddressAndScheme() throws Exception {
        assertThat(observeRequest("--MANHWA_TRUSTED_PROXY_PATTERN=127[.]0[.]0[.]1"))
                .isEqualTo("198.51.100.42 https reader.example");
    }

    private static String observeRequest(String... properties) throws Exception {
        var args = new ArrayList<>(List.of("--server.address=127.0.0.1", "--server.port=0",
                "--spring.main.banner-mode=off"));
        args.addAll(List.of(properties));
        try (var context = new SpringApplicationBuilder(TestServer.class).run(args.toArray(String[]::new));
                var client = HttpClient.newHttpClient()) {
            int port = ((ServletWebServerApplicationContext) context).getWebServer().getPort();
            HttpRequest request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/request-info"))
                    .header("X-Forwarded-For", "198.51.100.42")
                    .header("X-Forwarded-Proto", "https")
                    .header("X-Forwarded-Host", "reader.example")
                    .build();
            HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
            assertThat(response.statusCode()).isEqualTo(200);
            return response.body();
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    @ImportAutoConfiguration({
            EmbeddedWebServerFactoryCustomizerAutoConfiguration.class,
            ServletWebServerFactoryAutoConfiguration.class,
            DispatcherServletAutoConfiguration.class,
            WebMvcAutoConfiguration.class
    })
    @Import(RequestInfoController.class)
    static class TestServer {
    }

    @TestComponent
    @RestController
    static class RequestInfoController {
        @GetMapping("/request-info")
        String requestInfo(HttpServletRequest request) {
            return request.getRemoteAddr() + " " + request.getScheme() + " " + request.getServerName();
        }
    }
}
