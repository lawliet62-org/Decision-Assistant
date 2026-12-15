package com.decisionassistant.notification;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 로컬 HTTP fixture로 Resend 요청 구성과 실패 처리를 검증한다. 실제 네트워크를 쓰지 않는다. */
class ResendReminderDeliveryAdapterTest {
    private static final UUID REMINDER = UUID.fromString("00000000-0000-0000-0000-00000000c0de");
    private static final String LINK = "https://app.example.com/decisions/00000000-0000-0000-0000-000000000001#outcome";
    private final List<Captured> requests = new CopyOnWriteArrayList<>();
    private HttpServer server;
    private String baseUrl;
    private volatile int status = 200;
    private volatile String responseBody = "{\"id\":\"message-1\"}";

    record Captured(String method, String path, String authorization, String idempotencyKey, String contentType, String body) {}

    @BeforeEach void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            requests.add(capture(exchange));
            var bytes = responseBody.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
            if (bytes.length > 0) exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
        baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterEach void stop() { server.stop(0); }

    private static Captured capture(HttpExchange exchange) throws IOException {
        var headers = exchange.getRequestHeaders();
        return new Captured(exchange.getRequestMethod(), exchange.getRequestURI().getPath(), headers.getFirst("Authorization"),
                headers.getFirst("Idempotency-Key"), headers.getFirst("Content-Type"),
                new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
    }

    private ResendReminderDeliveryAdapter adapter(boolean enabled, String key) {
        return new ResendReminderDeliveryAdapter(new ReminderProperties(enabled, baseUrl, key, "Decision Assistant <from@example.com>"),
                RestClient.builder());
    }

    private ResendReminderDeliveryAdapter adapter() { return adapter(true, "fixture-resend-key"); }

    @Test void sendsOneIdempotentEmailRequestWithOnlyTheRequiredFields() {
        assertThat(adapter().send(REMINDER, "owner@example.com", "무선 이어폰 비교", LINK)).isEqualTo("message-1");

        assertThat(requests).singleElement().satisfies(request -> {
            assertThat(request.method()).isEqualTo("POST");
            assertThat(request.path()).isEqualTo("/emails");
            assertThat(request.authorization()).isEqualTo("Bearer fixture-resend-key");
            assertThat(request.idempotencyKey()).isEqualTo("outcome-reminder/" + REMINDER);
            assertThat(request.contentType()).startsWith("application/json");
            assertThat(request.body()).doesNotContain("fixture-resend-key");
            var body = JsonMapper.builder().build().readTree(request.body());
            assertThat(body.propertyNames()).containsExactlyInAnyOrder("from", "to", "subject", "html");
            assertThat(body.path("from").asText()).isEqualTo("Decision Assistant <from@example.com>");
            assertThat(body.path("to").asText()).isEqualTo("owner@example.com");
            assertThat(body.path("subject").asText()).isEqualTo("선택은 실제로 잘 맞았나요?");
            assertThat(body.path("html").asText()).contains("<a href=\"" + LINK + "\">");
        });
    }

    @Test void retryingTheSameReminderReusesTheIdempotencyKey() {
        var adapter = adapter();
        adapter.send(REMINDER, "owner@example.com", "비교", LINK);
        adapter.send(REMINDER, "owner@example.com", "비교", LINK);
        adapter.send(UUID.fromString("00000000-0000-0000-0000-00000000beef"), "owner@example.com", "비교", LINK);
        assertThat(requests).extracting(Captured::idempotencyKey).containsExactly(
                "outcome-reminder/" + REMINDER, "outcome-reminder/" + REMINDER,
                "outcome-reminder/00000000-0000-0000-0000-00000000beef");
    }

    @ParameterizedTest
    @CsvSource(value = {"false,fixture-resend-key", "true,NULL", "true,' '", "true,disabled"}, nullValues = "NULL")
    void unconfiguredDeliveryFailsWithoutContactingTheProvider(boolean enabled, String key) {
        assertThat(new ReminderProperties(enabled, baseUrl, key, "from@example.com").configured()).isFalse();
        assertThatThrownBy(() -> adapter(enabled, key).send(REMINDER, "owner@example.com", "비교", LINK))
                .isInstanceOf(IllegalStateException.class);
        assertThat(requests).isEmpty();
    }

    @Test void configuredRequiresEnabledAndUsableKey() {
        assertThat(new ReminderProperties(true, baseUrl, "key", "from@example.com").configured()).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"id\":null}", ""})
    void acceptedResponseWithoutMessageIdReturnsNull(String body) {
        responseBody = body;
        assertThat(adapter().send(REMINDER, "owner@example.com", "비교", LINK)).isNull();
        assertThat(requests).hasSize(1);
    }

    @ParameterizedTest
    @ValueSource(ints = {400, 401, 422, 429, 500, 503})
    void providerErrorIsThrownWithoutRetry(int code) {
        status = code;
        responseBody = "{\"message\":\"rejected\"}";
        assertThatThrownBy(() -> adapter().send(REMINDER, "owner@example.com", "비교", LINK))
                .isInstanceOfSatisfying(RestClientResponseException.class,
                        error -> assertThat(error.getStatusCode().value()).isEqualTo(code))
                .hasMessageNotContaining("fixture-resend-key");
        assertThat(requests).hasSize(1);
    }

    @Test void diagnosticsDoNotExposeTheApiKey() {
        assertThat(new ReminderProperties(true, baseUrl, "fixture-resend-key", "from@example.com").toString())
                .doesNotContain("fixture-resend-key").contains("enabled=true");
    }
}
