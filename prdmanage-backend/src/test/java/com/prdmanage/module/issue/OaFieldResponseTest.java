package com.prdmanage.module.issue;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

class OaFieldResponseTest {
    private static final String EMPTY = "{\"code\":\"0\",\"data\":[]}";
    private final ObjectMapper json = new ObjectMapper();
    private final AtomicReference<String> requestBody = new AtomicReference<>();
    private final AtomicInteger requests = new AtomicInteger();
    private final CountDownLatch started = new CountDownLatch(1);
    private final CountDownLatch release = new CountDownLatch(1);
    private final OaWorkflowClient.Token token = new OaWorkflowClient.Token();
    private HttpServer server;
    private OaWorkflowClient client;

    private record Settings(String endpointUrl, String startDate, int timeoutSeconds)
            implements OaWorkflowClient.Settings {
        public String workflowType() { return "BSCM04"; }
    }

    private Settings serve(int status, String body, int limit, boolean delayed) throws IOException {
        client = new OaWorkflowClient(json, Duration.ofSeconds(2), limit);
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/oa", exchange -> {
            try (exchange) {
                requests.incrementAndGet();
                requestBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                started.countDown();
                if (!"POST".equals(exchange.getRequestMethod())) {
                    exchange.sendResponseHeaders(405, -1);
                    return;
                }
                if (delayed) {
                    try {
                        if (!release.await(10, TimeUnit.SECONDS)) return;
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        return;
                    }
                }
                if (status == 307) exchange.getResponseHeaders().set("Location", "/oa/redirected");
                // Chunked transport ensures the byte limit cannot rely on Content-Length.
                exchange.sendResponseHeaders(status, 0);
                exchange.getResponseBody().write(body.getBytes(StandardCharsets.UTF_8));
            }
        });
        server.start();
        return new Settings("http://127.0.0.1:" + server.getAddress().getPort() + "/oa", null, 5);
    }

    @AfterEach
    void close() {
        release.countDown();
        if (client != null) client.close();
        if (server != null) server.stop(0);
    }

    @Test
    void acceptsEmptyArrayAndDistinguishesOmittedAndProvidedDate() throws IOException {
        var full = serve(200, EMPTY, 4096, false);
        assertThat(client.fetch(full, token).size()).isZero();
        assertThat(json.readTree(requestBody.get())).isEqualTo(json.readTree("{\"wftype\":\"BSCM04\"}"));
        client.fetch(new Settings(full.endpointUrl(), "2026-12-01", 5), token);
        assertThat(json.readTree(requestBody.get())).isEqualTo(
                json.readTree("{\"wftype\":\"BSCM04\",\"date\":\"2026-12-01\"}"));
    }

    @ParameterizedTest
    @ValueSource(ints = {201, 307, 500})
    void rejectsHttpErrorsAndNeverFollowsRedirects(int status) throws IOException {
        var settings = serve(status, EMPTY, 4096, false);
        assertThrows(IllegalStateException.class, () -> client.fetch(settings, token));
        assertThat(requests.get()).isOne();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{\"code\":0,\"data\":[]}", "{\"code\":false,\"data\":[]}", "{\"code\":\"1\",\"data\":[]}",
            "{\"data\":[]}", "{\"code\":\"0\"}", "{\"code\":\"0\",\"data\":null}",
            "{\"code\":\"0\",\"data\":{}}", "{\"code\":\"0\",\"data\":[{}",
            EMPTY + " {}", "not-json"
    })
    void rejectsInvalidEnvelopeAndIncompleteOrTrailingJson(String body) throws IOException {
        var settings = serve(200, body, 4096, false);
        assertThrows(IllegalStateException.class, () -> client.fetch(settings, token));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{\"code\":\"1\",\"code\":\"0\",\"data\":[]}",
            "{\"code\":\"0\",\"data\":[],\"data\":[{}]}",
            "{\"code\":\"0\",\"data\":[{\"danh\":\"first\"},{\"danh\":\"second\",\"nodename\":\"A\",\"nodename\":\"B\"}]}"
    })
    void rejectsDuplicateKeysBeforeAnyRowCanBeImported(String body) throws IOException {
        var settings = serve(200, body, 4096, false);
        assertThrows(IllegalStateException.class, () -> client.fetch(settings, token));
    }

    @ParameterizedTest
    @ValueSource(ints = {-1, 0, 1})
    void measuresResponseLimitInUtf8Bytes(int headroom) throws IOException {
        String body = "{\"code\":\"0\",\"data\":[{\"danh\":\"测试单\"}]}";
        int bytes = body.getBytes(StandardCharsets.UTF_8).length;
        var settings = serve(200, body, bytes + headroom, false);
        if (headroom < 0) {
            assertThrows(IllegalStateException.class, () -> client.fetch(settings, token));
        } else {
            assertThat(client.fetch(settings, token).size()).isOne();
        }
    }

    @Test
    void timesOutWithoutAResponse() throws IOException {
        var full = serve(200, EMPTY, 4096, true);
        var error = assertThrows(IllegalStateException.class,
                () -> client.fetch(new Settings(full.endpointUrl(), null, 1), token));
        assertThat(error.getMessage()).contains("超时");
        assertThat(requests.get()).isOne();
    }

    @Test
    void alreadyCancelledRequestNeverLeavesClient() throws IOException {
        var settings = serve(200, EMPTY, 4096, false);
        token.cancel();
        assertThrows(CancellationException.class, () -> client.fetch(settings, token));
        assertThat(requests.get()).isZero();
    }

    @Test
    void cancelsInFlightBeforeServerReleasesResponse() throws Exception {
        var settings = serve(200, EMPTY, 4096, true);
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var result = executor.submit(() -> client.fetch(settings, token));
            assertThat(started.await(3, TimeUnit.SECONDS)).isTrue();
            token.cancel();
            var error = assertThrows(ExecutionException.class, () -> result.get(2, TimeUnit.SECONDS));
            assertThat(error.getCause()).isInstanceOf(CancellationException.class);
        }
    }
}
