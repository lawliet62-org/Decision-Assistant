package com.decisionassistant.guidance;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;

import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.*;

class OpenAiCatalogResearchTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final OpenAiCatalogResearch.Task SAMSUNG = OpenAiCatalogResearch.Task.SAMSUNG;
    private static final String RESPONSE = """
            {"status":"completed","usage":{"input_tokens":100,"output_tokens":50},"output":[
            {"type":"web_search_call","action":{"type":"search","sources":[{"url":"https://www.samsung.com/sec/buds/"}]}},
            {"type":"message","content":[{"type":"output_text","text":"모델 및 가격은 확인 필요","annotations":[]}]}]}
            """;

    @Test void proposalsRequireOfficialSourcesSearchAndUsage() {
        var p = parse(SAMSUNG, RESPONSE);
        assertThat(p.text()).isEqualTo("모델 및 가격은 확인 필요");
        assertThat(p.sources()).containsExactly("https://www.samsung.com/sec/buds/");
        assertThat(p.searches()).isEqualTo(1);
        assertThat(p.inputTokens()).isEqualTo(100);
        assertThat(p.outputTokens()).isEqualTo(50);
    }

    static Stream<Arguments> rejectedResponses() {
        var evidence = "RESEARCH_EVIDENCE_OR_USAGE_MISSING";
        var outside = "RESEARCH_SOURCE_OUTSIDE_ALLOWLIST";
        return Stream.of(
                Arguments.of(RESPONSE.replace("completed", "incomplete"), "RESEARCH_INCOMPLETE_unknown"),
                Arguments.of(RESPONSE.replace("\"status\":\"completed\"", "\"status\":\"incomplete\",\"incomplete_details\":{\"reason\":\"max output\"}"), "RESEARCH_INCOMPLETE_unknown"),
                Arguments.of(RESPONSE.replace("www.samsung.com", "samsung.com.evil.example"), outside),
                Arguments.of(RESPONSE.replace("https://www.samsung.com", "http://www.samsung.com"), outside),
                Arguments.of(RESPONSE.replace("https://www.samsung.com", "https://user@www.samsung.com"), outside),
                Arguments.of(RESPONSE.replace("https://www.samsung.com", "https://www.samsung.com:443"), outside),
                Arguments.of(RESPONSE.replace("/sec/buds/", "/" + "a".repeat(2049)), outside),
                Arguments.of(RESPONSE.replace("\"annotations\":[]", "\"annotations\":[{\"type\":\"url_citation\",\"url\":\"https://evil.example/\"}]"), outside),
                Arguments.of(RESPONSE.replace("input_tokens", "missing_tokens"), evidence),
                Arguments.of(RESPONSE.replace(":100", ":-1"), evidence),
                Arguments.of(RESPONSE.replace(":50", ":50.5"), evidence),
                Arguments.of(RESPONSE.replace("\"search\"", "\"open_page\""), evidence),
                Arguments.of(RESPONSE.replace("모델 및 가격은 확인 필요", ""), evidence),
                Arguments.of(RESPONSE.replace("[{\"url\":\"https://www.samsung.com/sec/buds/\"}]", "[]"), evidence));
    }

    @ParameterizedTest @MethodSource("rejectedResponses")
    void rejectedResponseReportsItsSafeReason(String response, String reason) {
        assertThatThrownBy(() -> parse(SAMSUNG, response)).isExactlyInstanceOf(IllegalStateException.class).hasMessage(reason);
    }

    @Test void textAndSearchLimitsAreInclusive() {
        var text = "모델 및 가격은 확인 필요";
        assertThat(parse(SAMSUNG, RESPONSE.replace(text, "가".repeat(12000))).text()).hasSize(12000);
        assertThatThrownBy(() -> parse(SAMSUNG, RESPONSE.replace(text, "가".repeat(12001)))).hasMessage("RESEARCH_EVIDENCE_OR_USAGE_MISSING");
        var search = "{\"type\":\"web_search_call\",\"action\":{\"type\":\"search\",\"sources\":[]}},";
        var marker = "{\"type\":\"message\"";
        assertThat(parse(SAMSUNG, RESPONSE.replace(marker, search.repeat(2) + marker)).searches()).isEqualTo(3);
        assertThatThrownBy(() -> parse(SAMSUNG, RESPONSE.replace(marker, search.repeat(3) + marker))).hasMessage("RESEARCH_EVIDENCE_OR_USAGE_MISSING");
    }

    @Test void allowedRootDomainAndCitationsAreKeptOnceInOrder() {
        var response = RESPONSE.replace("[{\"url\":\"https://www.samsung.com/sec/buds/\"}]",
                        "[{\"url\":\"https://samsung.com/sec/\"},{\"url\":\"https://www.samsung.com/sec/buds/\"}]")
                .replace("\"annotations\":[]", "\"annotations\":[{\"type\":\"url_citation\",\"url\":\"https://samsung.com/sec/\"},"
                        + "{\"type\":\"url_citation\",\"url\":\"https://news.samsung.com/kr/\"},{\"type\":\"other\",\"url\":\"https://evil.example/\"}]");
        assertThat(parse(SAMSUNG, response).sources())
                .containsExactly("https://samsung.com/sec/", "https://www.samsung.com/sec/buds/", "https://news.samsung.com/kr/");
    }

    @ParameterizedTest @EnumSource(OpenAiCatalogResearch.Task.class)
    void requestKeepsCostControlsTaskDomainsAndOnlyTheTaskSubject(OpenAiCatalogResearch.Task task) {
        var request = JSON.valueToTree(OpenAiCatalogResearch.request(task));
        assertThat(request.path("model").asText()).isEqualTo(OpenAiCatalogResearch.MODEL);
        assertThat(request.path("store").asBoolean(true)).isFalse();
        assertThat(request.path("max_tool_calls").asInt()).isEqualTo(3);
        assertThat(request.path("max_output_tokens").asInt()).isEqualTo(4000);
        var tool = request.path("tools").path(0);
        assertThat(request.path("tools")).hasSize(1);
        assertThat(tool.path("type").asText()).isEqualTo("web_search");
        var domains = new ArrayList<String>();
        tool.path("filters").path("allowed_domains").forEach(domain -> domains.add(domain.asText()));
        assertThat(domains).containsExactlyElementsOf(task.domains);
        var otherSubjects = Stream.of(OpenAiCatalogResearch.Task.values()).filter(other -> other != task).map(other -> other.subject).toList();
        assertThat(request.path("input").asText()).contains(task.subject).doesNotContain(otherSubjects);
    }

    @Test void jblResearchUsesConfirmedKoreanAndSupportDomains() {
        var request = OpenAiCatalogResearch.request(OpenAiCatalogResearch.Task.JBL);
        var domains = JSON.valueToTree(request).path("tools").path(0).path("filters").path("allowed_domains");
        assertThat(domains.toString()).isEqualTo("[\"kr.jbl.com\",\"support.jbl.com\",\"samsung.com\"]");
        var jbl = RESPONSE.replace("https://www.samsung.com/sec/buds/", "https://kr.jbl.com/TOUR-PRO-3.html");
        assertThat(parse(OpenAiCatalogResearch.Task.JBL, jbl).sources()).containsExactly("https://kr.jbl.com/TOUR-PRO-3.html");
        for (var host : new String[]{"jbl.co.kr", "kr.jbl.com.evil.example", "other.jbl.com"}) {
            var outside = jbl.replace("kr.jbl.com", host);
            assertThatThrownBy(() -> parse(OpenAiCatalogResearch.Task.JBL, outside)).hasMessage("RESEARCH_SOURCE_OUTSIDE_ALLOWLIST");
        }
    }

    @ParameterizedTest @NullAndEmptySource @ValueSource(strings = {" ", "disabled", "test"})
    void unavailableKeyFailsBeforeAnyRequest(String key) throws Exception {
        try (var server = new FixtureServer(200, RESPONSE)) {
            assertThatThrownBy(() -> new OpenAiCatalogResearch(key, server.uri()).research(SAMSUNG))
                    .isExactlyInstanceOf(IllegalStateException.class).hasMessage("RESEARCH_KEY_UNAVAILABLE");
            assertThat(server.calls).hasValue(0);
        }
    }

    @Test void requestIsSentOnceWithBearerKeyAndTheFixedBody() throws Exception {
        try (var server = new FixtureServer(429, "")) {
            var failure = catchThrowableOfType(OpenAiCatalogResearch.ResearchFailure.class,
                    () -> new OpenAiCatalogResearch("fixture", server.uri()).research(SAMSUNG));
            assertThat(failure).hasMessage("HTTP_429");
            assertThat(failure.inputTokens).isNull();
            assertThat(server.calls).hasValue(1);
            assertThat(server.method).isEqualTo("POST");
            assertThat(server.authorization).isEqualTo("Bearer fixture");
            assertThat(server.upgrade).isNull();
            assertThat(JSON.readTree(server.body)).isEqualTo(JSON.valueToTree(OpenAiCatalogResearch.request(SAMSUNG)));
        }
    }

    static Stream<Arguments> errorResponses() {
        return Stream.of(
                Arguments.of(429, "{\"error\":{\"code\":\"rate_limit_exceeded\",\"param\":\"tools\",\"message\":\"secret detail\"}}", "HTTP_429_rate_limit_exceeded_tools"),
                Arguments.of(400, "{\"error\":{\"code\":\"bad code\",\"param\":\"input\"}}", "HTTP_400_input"),
                Arguments.of(500, "not json secret", "HTTP_500"));
    }

    @ParameterizedTest @MethodSource("errorResponses")
    void errorStatusKeepsOnlySafeCodeAndParameter(int status, String body, String reason) throws Exception {
        try (var server = new FixtureServer(status, body)) {
            assertThatThrownBy(() -> new OpenAiCatalogResearch("fixture", server.uri()).research(SAMSUNG))
                    .isInstanceOf(OpenAiCatalogResearch.ResearchFailure.class).hasMessage(reason);
            assertThat(server.calls).hasValue(1);
        }
    }

    @Test void oversizedResponseIsRejectedWithoutParsing() throws Exception {
        try (var server = new FixtureServer(200, "x".repeat(2_000_001))) {
            assertThatThrownBy(() -> new OpenAiCatalogResearch("fixture", server.uri()).research(SAMSUNG))
                    .isInstanceOf(OpenAiCatalogResearch.ResearchFailure.class).hasMessage("RESPONSE_TOO_LARGE");
        }
    }

    @Test void transportFailureIsReportedWithoutDetail() throws Exception {
        URI closed;
        try (var server = new FixtureServer(200, RESPONSE)) { closed = server.uri(); }
        assertThatThrownBy(() -> new OpenAiCatalogResearch("fixture", closed).research(SAMSUNG))
                .isExactlyInstanceOf(IllegalStateException.class).hasMessage("RESEARCH_REQUEST_FAILED");
    }

    @Test void incompleteResponsePreservesUsageAndSafeReason() throws Exception {
        var response = RESPONSE.replace("\"status\":\"completed\"", "\"status\":\"incomplete\",\"incomplete_details\":{\"reason\":\"max_output_tokens\"}");
        try (var server = new FixtureServer(200, response)) {
            var failure = catchThrowableOfType(OpenAiCatalogResearch.ResearchFailure.class,
                    () -> new OpenAiCatalogResearch("fixture", server.uri()).research(SAMSUNG));
            assertThat(failure).hasMessage("RESEARCH_INCOMPLETE_max_output_tokens");
            assertThat(failure.inputTokens).isEqualTo(100L);
            assertThat(failure.outputTokens).isEqualTo(50L);
        }
    }

    @Test void completedResponseIsReturnedAsUnreviewedProposal() throws Exception {
        try (var server = new FixtureServer(200, RESPONSE)) {
            var proposal = new OpenAiCatalogResearch("fixture", server.uri()).research(SAMSUNG);
            assertThat(proposal).isEqualTo(new OpenAiCatalogResearch.Proposal("모델 및 가격은 확인 필요",
                    List.of("https://www.samsung.com/sec/buds/"), 100, 50, 1));
        }
    }

    private static OpenAiCatalogResearch.Proposal parse(OpenAiCatalogResearch.Task task, String response) {
        return OpenAiCatalogResearch.parse(task, JSON.readTree(response));
    }

    /** 고정 응답을 돌려주고 받은 요청을 기록하는 local fixture. 외부 네트워크를 사용하지 않는다. */
    private static final class FixtureServer implements AutoCloseable {
        final AtomicInteger calls = new AtomicInteger();
        volatile String method, authorization, upgrade, body;
        private final HttpServer server;

        FixtureServer(int status, String response) throws Exception {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/responses", exchange -> {
                calls.incrementAndGet();
                method = exchange.getRequestMethod();
                authorization = exchange.getRequestHeaders().getFirst("Authorization");
                upgrade = exchange.getRequestHeaders().getFirst("Upgrade");
                body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                var bytes = response.getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
                if (bytes.length > 0) exchange.getResponseBody().write(bytes);
                exchange.close();
            });
            server.start();
        }

        URI uri() { return URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/responses"); }
        @Override public void close() { server.stop(0); }
    }
}
