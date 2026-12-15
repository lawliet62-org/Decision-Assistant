package com.decisionassistant.lookup;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import static org.assertj.core.api.Assertions.*;

class SerperSearchProviderTest {
    @Test void sendsOnlyQueryAndReturnsOrganicResults() throws Exception {
        var body = new AtomicReference<String>();
        var key = new AtomicReference<String>();
        var calls = new AtomicInteger();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/search", exchange -> {
            calls.incrementAndGet();
            body.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            key.set(exchange.getRequestHeaders().getFirst("X-API-KEY"));
            var bytes = """
                    {"organic":[{"title":"Buds","link":"https://example.com/buds","snippet":"Product page"}]}
                    """.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
        try {
            var adapter = adapter(server, Duration.ofSeconds(2));
            assertThat(adapter.search("Buds", 5)).singleElement().satisfies(item -> {
                assertThat(item.title()).isEqualTo("Buds");
                assertThat(item.url()).isEqualTo("https://example.com/buds");
            });
            assertThat(body.get()).contains("\"q\":\"Buds\"", "\"num\":5").doesNotContain("intent", "owner");
            assertThat(key.get()).isEqualTo("test-secret");
            assertThat(calls.get()).isEqualTo(1);
        } finally { server.stop(0); }
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(ints = {204, 301, 401, 429, 500})
    void upstreamFailureIsSanitizedAndNotRetried(int status) throws Exception {
        var calls = new AtomicInteger();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/search", exchange -> {
            calls.incrementAndGet();
            var bytes = "test-secret and raw query".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
        try {
            assertThatThrownBy(() -> adapter(server, Duration.ofSeconds(2)).search("Buds", 5))
                    .isInstanceOf(LookupException.class).hasMessageNotContaining("test-secret")
                    .hasMessageNotContaining("raw query");
            assertThat(calls.get()).isEqualTo(1);
        } finally { server.stop(0); }
    }

    @Test void timeoutIsBoundedAndDoesNotRetry() throws Exception {
        var calls = new AtomicInteger();
        var releaseResponse = new java.util.concurrent.CountDownLatch(1);
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/search", exchange -> {
            calls.incrementAndGet();
            try { releaseResponse.await(10, java.util.concurrent.TimeUnit.SECONDS); }
            catch (InterruptedException exception) { Thread.currentThread().interrupt(); }
            exchange.close();
        });
        server.start();
        try {
            assertThatThrownBy(() -> adapter(server, Duration.ofSeconds(2)).search("Buds", 5))
                    .isInstanceOfSatisfying(LookupException.class, error -> assertThat(error.code()).isEqualTo("SEARCH_TIMEOUT"));
            assertThat(calls.get()).isEqualTo(1);
        } finally { releaseResponse.countDown(); server.stop(0); }
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"not json", "{}", "{\"organic\":{}}", "{\"organic\":\"x\"}", "[]"})
    void malformedPayloadFailsWithoutExposingBody(String body) throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/search", exchange -> {
            var bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, bytes.length);
            exchange.getResponseBody().write(bytes); exchange.close();
        });
        server.start();
        try {
            assertThatThrownBy(() -> adapter(server, Duration.ofSeconds(2)).search("Buds", 5))
                    .isInstanceOfSatisfying(LookupException.class, error -> assertThat(error.code()).isEqualTo("SEARCH_PROVIDER_UNAVAILABLE"));
        } finally { server.stop(0); }
    }

    @Test void disabledSearchFailsClosedWithoutHttpCall() throws Exception {
        var calls = new AtomicInteger();
        var server = server(exchange -> { calls.incrementAndGet(); respond(exchange, 200, "{\"organic\":[]}"); });
        try {
            var disabled = new SerperSearchProvider(new SearchProperties(false, "test-secret", 1000),
                    URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/search"), Duration.ofSeconds(2));
            assertThatThrownBy(() -> disabled.search("Buds", 5)).isInstanceOfSatisfying(LookupException.class, error -> {
                assertThat(error.status()).isEqualTo(503);
                assertThat(error.code()).isEqualTo("SEARCH_DISABLED");
            });
            assertThat(calls.get()).isZero();
        } finally { server.stop(0); }
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({"1,1", "3,3", "5,5", "10,5"})
    void requestBodyContainsOnlyQueryCountAndLocaleWithClampedCount(int limit, int expectedNum) throws Exception {
        var body = new AtomicReference<String>();
        var contentType = new AtomicReference<String>();
        var method = new AtomicReference<String>();
        var server = server(exchange -> {
            method.set(exchange.getRequestMethod());
            contentType.set(exchange.getRequestHeaders().getFirst("Content-Type"));
            body.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            respond(exchange, 200, "{\"organic\":[]}");
        });
        try {
            assertThat(adapter(server, Duration.ofSeconds(2)).search("갤럭시 버즈", limit)).isEmpty();
            var request = tools.jackson.databind.json.JsonMapper.builder().build().readTree(body.get());
            assertThat(method.get()).isEqualTo("POST");
            assertThat(contentType.get()).isEqualTo("application/json");
            assertThat(request.propertyNames()).containsExactlyInAnyOrder("q", "num", "gl", "hl");
            assertThat(request.path("q").asText()).isEqualTo("갤럭시 버즈");
            assertThat(request.path("num").asInt()).isEqualTo(expectedNum);
            assertThat(request.path("gl").asText()).isEqualTo("kr");
            assertThat(request.path("hl").asText()).isEqualTo("ko");
            assertThat(body.get()).doesNotContain("test-secret");
        } finally { server.stop(0); }
    }

    @Test void emptyOrganicListIsAnEmptyResultNotAFailure() throws Exception {
        var server = server(exchange -> respond(exchange, 200, "{\"organic\":[]}"));
        try { assertThat(adapter(server, Duration.ofSeconds(2)).search("Buds", 5)).isEmpty(); }
        finally { server.stop(0); }
    }

    @Test void skipsIncompleteOrOversizedItemsAndTruncatesText() throws Exception {
        var mapper = tools.jackson.databind.json.JsonMapper.builder().build();
        var longLink = "https://example.com/" + "a".repeat(2048 - "https://example.com/".length());
        var tooLongLink = longLink + "b";
        var payload = mapper.writeValueAsString(java.util.Map.of("organic", List.of(
                java.util.Map.of("title", " ", "link", "https://example.com/blank-title"),
                java.util.Map.of("title", "No link"),
                java.util.Map.of("title", "Blank link", "link", " "),
                java.util.Map.of("title", "Too long", "link", tooLongLink),
                java.util.Map.of("title", "t".repeat(201), "link", longLink, "snippet", "s".repeat(501)),
                java.util.Map.of("title", "No snippet", "link", "https://example.com/no-snippet"))));
        var server = server(exchange -> respond(exchange, 200, payload));
        try {
            var results = adapter(server, Duration.ofSeconds(2)).search("Buds", 5);
            assertThat(results).hasSize(2);
            assertThat(results.get(0).url()).hasSize(2048).isEqualTo(longLink);
            assertThat(results.get(0).title()).isEqualTo("t".repeat(200));
            assertThat(results.get(0).description()).isEqualTo("s".repeat(500));
            assertThat(results.get(1).title()).isEqualTo("No snippet");
            assertThat(results.get(1).description()).isEmpty();
        } finally { server.stop(0); }
    }

    @Test void returnsAtMostTheRequestedNumberOfItemsWithoutFilteringUrlsOrDuplicates() throws Exception {
        // 공개 URL 검증과 중복 제거는 ProductLookupService가 한다. adapter는 응답 순서대로 개수만 제한한다.
        var server = server(exchange -> respond(exchange, 200, """
                {"organic":[{"title":"A","link":"http://127.0.0.1/a"},{"title":"A2","link":"http://127.0.0.1/a"},
                {"title":"B","link":"https://example.com/b"},{"title":"C","link":"https://example.com/c"}]}
                """));
        try {
            assertThat(adapter(server, Duration.ofSeconds(2)).search("Buds", 3))
                    .extracting(com.decisionassistant.guidance.WebSearchProvider.SearchResult::title).containsExactly("A", "A2", "B");
        } finally { server.stop(0); }
    }

    @Test void connectionFailureIsSanitizedProviderUnavailable() throws Exception {
        var server = server(exchange -> respond(exchange, 200, "{}"));
        var adapter = adapter(server, Duration.ofSeconds(2));
        server.stop(0);
        assertThatThrownBy(() -> adapter.search("Buds", 5)).isInstanceOfSatisfying(LookupException.class, error -> {
            assertThat(error.status()).isEqualTo(502);
            assertThat(error.code()).isEqualTo("SEARCH_PROVIDER_UNAVAILABLE");
            assertThat(error.getMessage()).doesNotContain("127.0.0.1", "test-secret");
        });
    }

    @Test void interruptionIsReportedAsUnavailableAndRestoresTheInterruptFlag() throws Exception {
        var server = server(exchange -> respond(exchange, 200, "{\"organic\":[]}"));
        try {
            var adapter = adapter(server, Duration.ofSeconds(2));
            Thread.currentThread().interrupt();
            try {
                assertThatThrownBy(() -> adapter.search("Buds", 5)).isInstanceOfSatisfying(LookupException.class,
                        error -> assertThat(error.code()).isEqualTo("SEARCH_PROVIDER_UNAVAILABLE"));
                assertThat(Thread.currentThread().isInterrupted()).isTrue();
            } finally { Thread.interrupted(); }
        } finally { server.stop(0); }
    }

    @Test void timeoutMapsTo504() throws Exception {
        var release = new java.util.concurrent.CountDownLatch(1);
        var server = server(exchange -> {
            try { release.await(10, java.util.concurrent.TimeUnit.SECONDS); }
            catch (InterruptedException exception) { Thread.currentThread().interrupt(); }
            exchange.close();
        });
        try {
            assertThatThrownBy(() -> adapter(server, Duration.ofMillis(300)).search("Buds", 5))
                    .isInstanceOfSatisfying(LookupException.class, error -> assertThat(error.status()).isEqualTo(504));
        } finally { release.countDown(); server.stop(0); }
    }

    @Test void providerNameIsSerper() {
        assertThat(new SerperSearchProvider(new SearchProperties(false, null, 1)).name()).isEqualTo("serper");
    }

    private static HttpServer server(com.sun.net.httpserver.HttpHandler handler) throws java.io.IOException {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/search", handler);
        server.start();
        return server;
    }

    private static void respond(com.sun.net.httpserver.HttpExchange exchange, int status, String body) throws java.io.IOException {
        var bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }

    private SerperSearchProvider adapter(HttpServer server, Duration timeout) {
        return new SerperSearchProvider(new SearchProperties(true, "test-secret", 1000),
                URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/search"), timeout);
    }
}
