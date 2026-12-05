package com.decisionassistant.ai;

import com.decisionassistant.decision.DecisionTypes;
import com.decisionassistant.decision.MemoryInsightContracts;
import com.decisionassistant.evaluation.DecisionSnapshot;
import com.decisionassistant.guidance.DiscoveryContracts.DiscoveryInput;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.OpenAiChatOptions;
import tools.jackson.databind.ObjectMapper;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

import static com.decisionassistant.ai.AiContracts.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** HTTP만 로컬 fixture로 대체하고 provider adapter의 요청 구성과 응답 해석을 실행한다. */
class DecisionAdapterHttpTest {

    private static final String API_KEY = "test-placeholder-key";
    private final ObjectMapper mapper = new ObjectMapper();
    private final List<Request> requests = new CopyOnWriteArrayList<>();
    private HttpServer server;
    private volatile int status = 200;
    private volatile String content = "{}";

    record Request(String uri, String authorization, String body) {
    }

    @BeforeEach
    void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            requests.add(new Request(exchange.getRequestURI().toString(),
                    exchange.getRequestHeaders().getFirst("Authorization"),
                    new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)));
            var payload = (status == 200 ? completion(content)
                    : "{\"error\":{\"message\":\"Incorrect API key provided\",\"type\":\"invalid_request_error\"}}")
                    .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, payload.length);
            exchange.getResponseBody().write(payload);
            exchange.close();
        });
        server.start();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private String completion(String message) {
        var choice = new java.util.LinkedHashMap<String, Object>();
        choice.put("index", 0);
        choice.put("message", java.util.Map.of("role", "assistant", "content", message));
        choice.put("finish_reason", "stop");
        return mapper.writeValueAsString(java.util.Map.of("id", "fixture", "object", "chat.completion", "created", 0,
                "model", "fixture", "choices", List.of(choice),
                "usage", java.util.Map.of("prompt_tokens", 31, "completion_tokens", 7, "total_tokens", 38)));
    }

    private OpenAiChatModel model() {
        return OpenAiChatModel.builder().options(fixtureOptions().maxRetries(0).build()).build();
    }

    /** SDK 기본 재시도 설정을 그대로 둔 model. adapter가 스스로 재시도를 끄는지 확인할 때 쓴다. */
    private OpenAiChatModel modelWithDefaultRetries() {
        return OpenAiChatModel.builder().options(fixtureOptions().build()).build();
    }

    private OpenAiChatOptions.Builder fixtureOptions() {
        return OpenAiChatOptions.builder().apiKey(API_KEY)
                .baseUrl("http://127.0.0.1:" + server.getAddress().getPort()).model("chat-model");
    }

    private OpenAiDecisionAdapter openAi() {
        return openAi(model());
    }

    private OpenAiDecisionAdapter openAi(OpenAiChatModel model) {
        return new OpenAiDecisionAdapter(ChatClient.builder(model), mapper,
                new AiProperties(true, "openai", "configured-model", Duration.ofSeconds(3)), model, API_KEY);
    }

    private static StructureInput input() {
        return new StructureInput("노트북 비교", "출장용", "가벼운 제품", List.of(
                new OptionInput(UUID.fromString("00000000-0000-0000-0000-00000000000a"), "후보 A", null, "무게 1.1kg")),
                List.of(new CriterionInput("무게", DecisionTypes.CriterionKind.NUMERIC_UTILITY, "kg")));
    }

    private static final String PROPOSAL = """
            {"criteria":[{"name":"무게","kind":"NUMERIC_UTILITY","direction":"LOWER_BETTER","suggestedWeight":2,
              "worstAnchor":2.0,"bestAnchor":1.0,"unit":"kg","rationale":"휴대"}],
             "values":[{"optionId":"00000000-0000-0000-0000-00000000000a","criterionName":"무게","numericValue":1.1,
              "rating":3,"certainty":"ESTIMATED","evidenceNote":"사양"}],
             "constraints":[],"missingInformation":["배터리"],"assumptions":[]}
            """;

    private static final String ASSESSMENT = """
            {"recommendedOptionId":"00000000-0000-0000-0000-00000000000a","abstained":false,"summary":"가벼움","decisiveFactors":["무게"],
             "tradeOffs":[],"assumptions":[],"risks":["정보 부족"]}
            """;

    private static DecisionSnapshot snapshot() {
        return new DecisionSnapshot(UUID.randomUUID(), 0, "노트북 비교", null, null, List.of(), List.of(), List.of());
    }

    @Test
    void openAiStructureSendsDraftAsJsonAndParsesProposalWithUsage() {
        content = PROPOSAL;

        var result = openAi().structure(input());

        assertThat(result.inputTokens()).isEqualTo(31);
        assertThat(result.outputTokens()).isEqualTo(7);
        assertThat(result.value().values()).singleElement().satisfies(value -> {
            assertThat(value.optionId()).isEqualTo("00000000-0000-0000-0000-00000000000a");
            assertThat(value.numericValue()).isEqualByComparingTo("1.1");
            assertThat(value.certainty()).isEqualTo("ESTIMATED");
        });
        assertThat(result.value().missingInformation()).containsExactly("배터리");
        assertThat(requests).singleElement().satisfies(request -> {
            var body = mapper.readTree(request.body());
            assertThat(body.get("model").asString()).isEqualTo("chat-model");
            // 구조화 입력 전체가 JSON으로 전달되고 provider structured output schema가 요청된다.
            assertThat(request.body()).contains("무게 1.1kg", "출장용", "\\\"unit\\\":\\\"kg\\\"");
            assertThat(body.get("response_format").get("type").asString()).isEqualTo("json_schema");
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "not json", "{\"criteria\":\"wrong-type\"}"})
    void openAiStructureRejectsEmptyMalformedOrSchemaMismatchedOutput(String output) {
        content = output;

        assertThatThrownBy(() -> openAi().structure(input())).isInstanceOf(RuntimeException.class);
    }

    @Test
    void openAiAssessParsesRecommendation() {
        content = ASSESSMENT;

        var result = openAi().assess(snapshot());

        assertThat(result.value().abstained()).isFalse();
        assertThat(result.value().recommendedOptionId()).isEqualTo("00000000-0000-0000-0000-00000000000a");
        assertThat(result.value().decisiveFactors()).containsExactly("무게");
        assertThat(result.value().risks()).containsExactly("정보 부족");
        assertThat(requests).singleElement().extracting(Request::body).asString().contains("노트북 비교");
    }

    @Test
    void openAiDiscoveryUsesConfiguredModelAndDisablesProviderStorage() {
        content = "not json";

        assertThatThrownBy(() -> openAi().discover(
                new DiscoveryInput("노트북", null, null, null, List.of("가격"), List.of(), List.of())))
                .isInstanceOf(RuntimeException.class);

        assertThat(requests).singleElement().satisfies(request -> {
            var body = mapper.readTree(request.body());
            assertThat(body.get("model").asString()).isEqualTo("configured-model");
            assertThat(body.get("store").asBoolean()).isFalse();
        });
    }

    @Test
    void openAiInterpretationFailureMakesExactlyOneRequest() {
        status = 429;

        assertThatThrownBy(() -> openAi(modelWithDefaultRetries()).interpret(new MemoryInsightContracts.Input(
                "노트북 비교", null, null, null, List.of())))
                .isInstanceOf(RuntimeException.class);

        assertThat(requests).hasSize(1);
    }

    @Test
    void apiKeyTravelsOnlyInTheAuthorizationHeaderAndNeverInErrors() {
        status = 401;

        assertThatThrownBy(() -> openAi().structure(input())).satisfies(failure -> {
            for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
                assertThat(String.valueOf(cause.getMessage())).doesNotContain(API_KEY);
            }
        });

        assertThat(requests).isNotEmpty().allSatisfy(request -> {
            assertThat(request.authorization()).isEqualTo("Bearer " + API_KEY);
            assertThat(request.uri()).doesNotContain(API_KEY);
            assertThat(request.body()).doesNotContain(API_KEY);
        });
    }

    @Test
    void geminiStructureAndAssessUseTheConfiguredChatClient() {
        var adapter = new GeminiDecisionAdapter(ChatClient.builder(model()), mapper,
                new AiProperties(true, "gemini", "configured-model", Duration.ofSeconds(3)), API_KEY);
        try {
            content = PROPOSAL;
            var structure = adapter.structure(input());
            content = ASSESSMENT;
            var assessment = adapter.assess(snapshot());

            assertThat(structure.value().criteria()).singleElement()
                    .satisfies(criterion -> assertThat(criterion.direction()).isEqualTo("LOWER_BETTER"));
            assertThat(structure.inputTokens()).isEqualTo(31);
            assertThat(assessment.value().decisiveFactors()).containsExactly("무게");
            assertThat(requests).hasSize(2);
            assertThat(requests.getFirst().body()).contains("무게 1.1kg");
        } finally {
            adapter.closeDiscoveryProvider();
        }
    }
}
