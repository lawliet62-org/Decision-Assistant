package com.decisionassistant.guidance;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import static org.assertj.core.api.Assertions.*;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

/** loopback fixture server만 사용한다. 외부 네트워크와 DNS 조회를 하지 않는다. */
class SpecificationPageFetcherTest {
    private HttpServer server;
    private java.util.concurrent.ExecutorService executor;
    private String base;
    private final AtomicInteger internalHits = new AtomicInteger();

    @BeforeEach void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        executor = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor();
        server.setExecutor(executor);
        // redirect가 따라가면 호출되는 내부 대상
        server.createContext("/internal", exchange -> {
            internalHits.incrementAndGet();
            var body = "internal".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            try (var out = exchange.getResponseBody()) { out.write(body); }
        });
        server.start();
        base = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterEach void stop() { server.stop(0); executor.close(); }

    @Test void boundsTheWholeBodyAndRejectsOversizeOrRedirects() throws Exception {
        var release = new CountDownLatch(1);
        var bodyStarted = new CountDownLatch(1);
        server.createContext("/ok", exchange -> {
            var body = "사양".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            try (var out = exchange.getResponseBody()) { out.write(body); }
        });
        server.createContext("/large", exchange -> {
            exchange.sendResponseHeaders(200, 0);
            try (var out = exchange.getResponseBody()) { out.write(new byte[17]); }
        });
        server.createContext("/redirect", exchange -> {
            exchange.getResponseHeaders().add("Location", "/ok");
            exchange.sendResponseHeaders(302, -1); exchange.close();
        });
        server.createContext("/slow", exchange -> {
            exchange.sendResponseHeaders(200, 0);
            try (var out = exchange.getResponseBody()) {
                out.write('x'); out.flush();
                bodyStarted.countDown();
                release.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        });
        try {
            assertThat(SpecificationPageFetcher.fetch(URI.create(base + "/ok"), Duration.ofSeconds(3), 16)).isEqualTo("사양");
            assertThatThrownBy(() -> SpecificationPageFetcher.fetch(URI.create(base + "/large"), Duration.ofSeconds(3), 16))
                    .hasRootCauseMessage("SOURCE_TOO_LARGE");
            assertThatThrownBy(() -> SpecificationPageFetcher.fetch(URI.create(base + "/redirect"), Duration.ofSeconds(3), 16))
                    .hasRootCauseMessage("SOURCE_UNAVAILABLE_HTTP_302");
            assertTimeoutPreemptively(Duration.ofSeconds(4), () -> assertThatThrownBy(
                    () -> SpecificationPageFetcher.fetch(URI.create(base + "/slow"), Duration.ofSeconds(1), 16))
                    .isInstanceOf(java.util.concurrent.TimeoutException.class));
            assertThat(bodyStarted.await(1, TimeUnit.SECONDS)).isTrue();
        } finally { release.countDown(); }
    }

    @Test void acceptsABodyExactlyAtTheLimitAndRejectsOneByteMore() throws Exception {
        server.createContext("/exact", exchange -> {
            exchange.sendResponseHeaders(200, 0);
            try (var out = exchange.getResponseBody()) { out.write("a".repeat(16).getBytes(StandardCharsets.UTF_8)); }
        });
        server.createContext("/over", exchange -> {
            exchange.sendResponseHeaders(200, 0);
            try (var out = exchange.getResponseBody()) { out.write("a".repeat(17).getBytes(StandardCharsets.UTF_8)); }
        });
        assertThat(SpecificationPageFetcher.fetch(URI.create(base + "/exact"), Duration.ofSeconds(3), 16)).isEqualTo("a".repeat(16));
        assertThatThrownBy(() -> SpecificationPageFetcher.fetch(URI.create(base + "/over"), Duration.ofSeconds(3), 16))
                .hasRootCauseMessage("SOURCE_TOO_LARGE");
    }

    @Test void countsTheLimitAcrossChunksInsteadOfPerChunk() {
        server.createContext("/chunks", exchange -> {
            exchange.sendResponseHeaders(200, 0);
            try (var out = exchange.getResponseBody()) {
                for (int i = 0; i < 4; i++) { out.write(new byte[10]); out.flush(); }
            }
        });
        assertThatThrownBy(() -> SpecificationPageFetcher.fetch(URI.create(base + "/chunks"), Duration.ofSeconds(3), 16))
                .hasRootCauseMessage("SOURCE_TOO_LARGE");
    }

    /** redirect를 따르지 않으므로 Location이 내부 주소를 가리켜도 요청하지 않는다. 허용 redirect 횟수는 0이다. */
    @ParameterizedTest
    @ValueSource(ints = {301, 302, 303, 307, 308})
    void neverFollowsRedirectsEvenToAnInternalTarget(int status) {
        server.createContext("/moved", exchange -> {
            exchange.getResponseHeaders().add("Location", base + "/internal");
            exchange.sendResponseHeaders(status, -1); exchange.close();
        });
        assertThatThrownBy(() -> SpecificationPageFetcher.fetch(URI.create(base + "/moved"), Duration.ofSeconds(3), 16))
                .hasRootCauseMessage("SOURCE_UNAVAILABLE_HTTP_" + status);
        assertThat(internalHits).hasValue(0);
    }

    @ParameterizedTest
    @ValueSource(ints = {201, 204, 404, 500, 503})
    void rejectsEveryStatusOtherThan200WithoutReadingTheBody(int status) {
        server.createContext("/status", exchange -> {
            var body = "error body".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, status == 204 ? -1 : body.length);
            if (status != 204) try (var out = exchange.getResponseBody()) { out.write(body); }
            exchange.close();
        });
        assertThatThrownBy(() -> SpecificationPageFetcher.fetch(URI.create(base + "/status"), Duration.ofSeconds(3), 16))
                .hasRootCauseMessage("SOURCE_UNAVAILABLE_HTTP_" + status);
    }

    @ParameterizedTest
    @ValueSource(strings = {"file:///etc/passwd", "ftp://example.com/a", "gopher://example.com/", "jar:file:/a.jar!/b"})
    void refusesNonHttpSchemesBeforeAnyRequest(String url) {
        assertThatThrownBy(() -> SpecificationPageFetcher.fetch(URI.create(url), Duration.ofSeconds(1), 16))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test void interruptedCallerCancelsTheRequestAndKeepsTheInterruptFlag() {
        var release = new CountDownLatch(1);
        server.createContext("/hang", exchange -> {
            try { release.await(5, TimeUnit.SECONDS); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            exchange.close();
        });
        try {
            Thread.currentThread().interrupt();
            assertThatThrownBy(() -> SpecificationPageFetcher.fetch(URI.create(base + "/hang"), Duration.ofSeconds(3), 16))
                    .isInstanceOf(InterruptedException.class);
            assertThat(Thread.interrupted()).as("interrupt flag 복원").isTrue();
        } finally { Thread.interrupted(); release.countDown(); }
    }

    @Test void defaultOverloadReadsASmallBody() throws Exception {
        server.createContext("/default", exchange -> {
            var body = "<html>ok</html>".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            try (var out = exchange.getResponseBody()) { out.write(body); }
        });
        assertThat(SpecificationPageFetcher.fetch(URI.create(base + "/default"))).isEqualTo("<html>ok</html>");
    }
}
