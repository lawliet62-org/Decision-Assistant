package com.decisionassistant;

import com.decisionassistant.ai.*;
import com.decisionassistant.decision.MemoryInsightContracts;
import com.decisionassistant.identity.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.*;
import tools.jackson.databind.*;
import java.time.*;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.any;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@Tag("integration") @Testcontainers @SpringBootTest @AutoConfigureMockMvc @ActiveProfiles("test")
@Import(DecisionApiIntegrationTest.TestSecurityConfiguration.class)
@org.springframework.test.annotation.DirtiesContext(classMode = org.springframework.test.annotation.DirtiesContext.ClassMode.AFTER_CLASS)
class MemoryInsightIntegrationTest {
    @Container @ServiceConnection static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:17-alpine");
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired ApplicationUserRepository users;
    @MockitoBean AiProperties properties;
    @MockitoBean MemoryInsightContracts.Interpreter interpreter;
    @Autowired ObjectMapper appMapper;
    final ObjectMapper mapper = new ObjectMapper();
    RequestPostProcessor owner;
    UUID source, current, resolution;

    @BeforeEach void setup() throws Exception {
        var id = UUID.randomUUID(); var email = id + "@example.com";
        users.saveAndFlush(new ApplicationUser(id, email, email, "요약 검증", Instant.now()));
        owner = authentication(UsernamePasswordAuthenticationToken.authenticated(new AppUserPrincipal(id, email, "요약 검증"), null,
                List.of(new SimpleGrantedAuthority("ROLE_USER"))));
        when(properties.enabled()).thenReturn(true); when(properties.provider()).thenReturn("fixture");
        when(properties.model()).thenReturn("fixture-model"); when(properties.timeout()).thenReturn(Duration.ofSeconds(5));
        when(interpreter.interpret(any())).thenReturn(result());
        var past = create(); source = UUID.fromString(past.path("id").asText());
        mvc.perform(post("/api/v1/decisions/{id}/resolutions", source).with(owner).with(csrf()).contentType("application/json")
                .content("{\"kind\":\"CHOSEN\",\"selectedOptionId\":\"" + past.path("options").get(0).path("id").asText()
                        + "\",\"reasonIds\":[\"compatibility\"],\"rationale\":\"사용하던 휴대폰과 연동\"}"))
                .andExpect(status().isCreated());
        var memories = mapper.readTree(mvc.perform(get("/api/v1/decisions/{id}", source).with(owner)).andReturn().getResponse().getContentAsString());
        resolution = UUID.fromString(memories.path("resolutions").get(0).path("id").asText());
        current = UUID.fromString(create().path("id").asText());
    }
    JsonNode create() throws Exception {
        return mapper.readTree(mvc.perform(post("/api/v1/decisions").with(owner).with(csrf()).contentType("application/json")
                .content("{\"intentText\":\"이어폰 비교\",\"templateKey\":\"EARBUDS\",\"selectedSources\":[{\"name\":\"Alpha\",\"url\":\"https://example.com/alpha\"}]}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
    }
    String url() { return "/api/v1/decisions/" + current + "/memories/" + resolution + "/insight"; }
    String hash() throws Exception {
        return mapper.readTree(mvc.perform(get(url()).with(owner)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).path("inputHash").asText();
    }
    org.springframework.test.web.servlet.ResultActions generate(String hash) throws Exception {
        return mvc.perform(post(url()).with(owner).with(csrf()).contentType("application/json")
                .content(mapper.writeValueAsString(Map.of("aiConsent", true, "sensitiveDataAcknowledged", true, "expectedInputHash", hash))));
    }
    AiContracts.AiResult<MemoryInsightContracts.Insight> result() {
        return new AiContracts.AiResult<>(new MemoryInsightContracts.Insight("연동을 이유로 선택했습니다.",
                "같은 연동이 필요하면 참고할 수 있습니다.", List.of("현재 사용하는 휴대폰 확인"), "구매·사용 결과는 미기록입니다."), 100, 50);
    }
    int insights() { return jdbc.queryForObject("select count(*) from memory_insights where decision_id=?", Integer.class, current); }
    int inputs() { return jdbc.queryForObject("select count(*) from memory_insight_inputs where decision_id=?", Integer.class, current); }
    static java.util.stream.Stream<String> missingConsent() {
        return java.util.stream.Stream.of("{\"expectedInputHash\":\"%s\"}",
                "{\"aiConsent\":false,\"sensitiveDataAcknowledged\":true,\"expectedInputHash\":\"%s\"}",
                "{\"aiConsent\":true,\"sensitiveDataAcknowledged\":false,\"expectedInputHash\":\"%s\"}",
                "{\"aiConsent\":true,\"sensitiveDataAcknowledged\":true,\"expectedInputHash\":\" \"}");
    }
    @org.junit.jupiter.params.ParameterizedTest @org.junit.jupiter.params.provider.MethodSource("missingConsent")
    void generationRequiresBothExplicitConsentsAndTheConfirmedHash(String body) throws Exception {
        mvc.perform(post(url()).with(owner).with(csrf()).contentType("application/json").content(body.formatted(hash())))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(interpreter);
        assertThat(inputs()).isZero();
        assertThat(insights()).isZero();
    }
    @Test void sentInputIsTheConfirmedPreviewWithoutCurrentNotesAndRunMetadataIsStored() throws Exception {
        // 다른 기록에서 복사한 현재 메모는 전송 입력과 hash에서 제외한다.
        jdbc.update("update decisions set context_notes='현재 메모: 비공개' where id=?", current);
        var preview = mapper.readTree(mvc.perform(get(url()).with(owner)).andExpect(status().isOk())
                .andExpect(jsonPath("$.available").value(true)).andExpect(jsonPath("$.provider").value("fixture"))
                .andExpect(jsonPath("$.saved").value(org.hamcrest.Matchers.nullValue()))
                .andReturn().getResponse().getContentAsString());
        assertThat(preview.path("input").path("currentContext").path("notes").isNull()).isTrue();
        assertThat(preview.toString()).doesNotContain("비공개");
        var frozenBeforeCall = new java.util.concurrent.atomic.AtomicInteger(-1);
        var sent = new java.util.concurrent.atomic.AtomicReference<MemoryInsightContracts.Input>();
        // answer 안에서 단언하면 실패가 AI 호출 실패(422)로 바뀌어 원인이 가려지므로 값만 기록한다.
        when(interpreter.interpret(any())).thenAnswer(call -> { frozenBeforeCall.set(inputs()); sent.set(call.getArgument(0)); return result(); });
        generate(preview.path("inputHash").asText()).andExpect(status().isOk())
                .andExpect(jsonPath("$.insight.summary").value("연동을 이유로 선택했습니다."))
                .andExpect(jsonPath("$.provider").value("fixture")).andExpect(jsonPath("$.model").value("fixture-model"))
                .andExpect(jsonPath("$.promptVersion").value(MemoryInsightContracts.PROMPT_VERSION))
                .andExpect(jsonPath("$.resolutionId").value(resolution.toString()))
                .andExpect(jsonPath("$.sourceDecisionId").value(source.toString()));
        assertThat(frozenBeforeCall.get()).isEqualTo(1);
        assertThat(sent.get().currentContext().notes()).isNull();
        assertThat(sent.get().source().resolutionId()).isEqualTo(resolution);
        assertThat(sha256(MemoryInsightContracts.PROMPT_VERSION + appMapper.writeValueAsString(sent.get())))
                .isEqualTo(preview.path("inputHash").asText());
        var row = jdbc.queryForMap("select m.provider, m.model, m.prompt_version, m.input_tokens, m.output_tokens, m.latency_ms, m.input_hash,"
                + " m.input_id = i.id as linked, i.snapshot ->> 'currentTitle' as title from memory_insights m join memory_insight_inputs i on i.decision_id = m.decision_id where m.decision_id=?", current);
        assertThat(row).containsEntry("provider", "fixture").containsEntry("model", "fixture-model")
                .containsEntry("prompt_version", MemoryInsightContracts.PROMPT_VERSION).containsEntry("input_tokens", 100L)
                .containsEntry("output_tokens", 50L).containsEntry("input_hash", preview.path("inputHash").asText())
                .containsEntry("linked", true).containsEntry("title", "이어폰 비교");
        assertThat((Long) row.get("latency_ms")).isNotNegative();
        assertThat(jdbc.queryForObject("select snapshot -> 'source' ->> 'rationale' from memory_insight_inputs where decision_id=?", String.class, current)).isEqualTo("사용하던 휴대폰과 연동");
    }
    @Test void sameInputReusesTheSavedResultAndSourceChangesInvalidateIt() throws Exception {
        var hash = hash();
        generate(hash).andExpect(status().isOk());
        generate(hash).andExpect(status().isOk()).andExpect(jsonPath("$.insight.summary").value("연동을 이유로 선택했습니다."));
        verify(interpreter, times(1)).interpret(any());
        assertThat(insights()).isEqualTo(1);
        mvc.perform(get(url()).with(owner)).andExpect(jsonPath("$.saved.provider").value("fixture"));
        // 원본 회고가 추가되면 입력이 바뀌므로 이전 결과를 보여 주지 않고 이전 hash 요청은 외부 호출 없이 거절한다.
        mvc.perform(post("/api/v1/decisions/{id}/outcome-check-ins", source).with(owner).with(csrf()).contentType("application/json")
                .content("{\"satisfaction\":2,\"expectationStatus\":\"NOT_MET\"}")).andExpect(status().isCreated());
        mvc.perform(get(url()).with(owner)).andExpect(jsonPath("$.saved").value(org.hamcrest.Matchers.nullValue()));
        var afterCheckIn = hash();
        assertThat(afterCheckIn).isNotEqualTo(hash);
        generate(hash).andExpect(status().isConflict());
        verify(interpreter, times(1)).interpret(any());
        // 바뀐 입력으로 다시 저장한 뒤 원본 이유(rationale)만 바꿔도 저장 결과를 재사용하지 않는다.
        generate(afterCheckIn).andExpect(status().isOk());
        verify(interpreter, times(2)).interpret(any());
        mvc.perform(get(url()).with(owner)).andExpect(jsonPath("$.saved.provider").value("fixture"));
        jdbc.update("update resolutions set rationale='변경된 이유' where id=?", resolution);
        mvc.perform(get(url()).with(owner)).andExpect(jsonPath("$.saved").value(org.hamcrest.Matchers.nullValue()));
        assertThat(hash()).isNotEqualTo(afterCheckIn);
        generate(afterCheckIn).andExpect(status().isConflict());
        verify(interpreter, times(2)).interpret(any());
        jdbc.update("update decisions set personalization_enabled=false where id=?", source);
        mvc.perform(get(url()).with(owner)).andExpect(status().isNotFound());
    }
    @Test void disabledAiKeepsThePreviewButNeverCallsTheProvider() throws Exception {
        when(properties.enabled()).thenReturn(false);
        var hash = mapper.readTree(mvc.perform(get(url()).with(owner)).andExpect(status().isOk())
                .andExpect(jsonPath("$.available").value(false)).andReturn().getResponse().getContentAsString()).path("inputHash").asText();
        generate(hash).andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.violations[0]").value("AI 요약이 현재 비활성입니다. 원문 기록을 참고하세요."));
        verifyNoInteractions(interpreter);
        assertThat(inputs()).isZero();
    }
    @Test void resolutionOutsideTheReusableListIsNotFound() throws Exception {
        var unknown = "/api/v1/decisions/" + current + "/memories/" + UUID.randomUUID() + "/insight";
        mvc.perform(get(unknown).with(owner)).andExpect(status().isNotFound());
        mvc.perform(post(unknown).with(owner).with(csrf()).contentType("application/json")
                .content("{\"aiConsent\":true,\"sensitiveDataAcknowledged\":true,\"expectedInputHash\":\"x\"}")).andExpect(status().isNotFound());
        verifyNoInteractions(interpreter);
    }
    @org.junit.jupiter.params.ParameterizedTest @org.junit.jupiter.params.provider.ValueSource(strings = {"source", "current"})
    void trashingEitherDecisionDuringProviderCallCannotStoreSummary(String trashed) throws Exception {
        var hash = hash();
        var target = trashed.equals("source") ? source : current;
        when(interpreter.interpret(any())).thenAnswer(call -> { jdbc.update("update decisions set deleted_at=now() where id=?", target); return result(); });
        generate(hash).andExpect(status().isNotFound());
        verify(interpreter, times(1)).interpret(any());
        assertThat(insights()).isZero();
        // 휴지통 이동은 영구 삭제가 아니므로 호출 전에 고정한 입력은 부모 수명을 따라 남는다.
        assertThat(inputs()).isEqualTo(1);
    }
    static String sha256(String value) throws Exception {
        return HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(value.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
    }
    @Test void deletionDuringProviderCallCannotStoreSummary() throws Exception {
        var hash = hash();
        when(interpreter.interpret(any())).thenAnswer(call -> { jdbc.update("delete from decisions where id=?", source); return result(); });
        generate(hash).andExpect(status().isNotFound());
        assertThat(jdbc.queryForObject("select count(*) from memory_insights where decision_id=?", Integer.class, current)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from memory_insight_inputs where decision_id=?", Integer.class, current)).isZero();
    }
    @Test void sourceOptOutDuringProviderCallCannotStoreSummary() throws Exception {
        var hash = hash();
        when(interpreter.interpret(any())).thenAnswer(call -> { jdbc.update("update decisions set personalization_enabled=false where id=?", source); return result(); });
        generate(hash).andExpect(status().isNotFound());
        assertThat(insights()).isZero();
    }
    @Test void hardDeleteCascadesDerivedSummary() throws Exception {
        generate(hash()).andExpect(status().isOk());
        jdbc.update("delete from decisions where id=?", source);
        assertThat(jdbc.queryForObject("select count(*) from memory_insights where decision_id=?", Integer.class, current)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from memory_insight_inputs where decision_id=?", Integer.class, current)).isZero();
    }
    @Test void foreignOwnerCannotPreviewOrGenerate() throws Exception {
        var foreignId = UUID.randomUUID(); var email = foreignId + "@example.com";
        users.saveAndFlush(new ApplicationUser(foreignId, email, email, "다른 사용자", Instant.now()));
        var foreign = authentication(UsernamePasswordAuthenticationToken.authenticated(new AppUserPrincipal(foreignId, email, "다른 사용자"), null, List.of(new SimpleGrantedAuthority("ROLE_USER"))));
        mvc.perform(get(url()).with(foreign)).andExpect(status().isNotFound());
        mvc.perform(post(url()).with(foreign).with(csrf()).contentType("application/json").content("{\"aiConsent\":true,\"sensitiveDataAcknowledged\":true,\"expectedInputHash\":\"foreign\"}"))
                .andExpect(status().isNotFound());
        verifyNoInteractions(interpreter);
        assertThat(inputs()).isZero();
    }
    @Test void malformedOutputIsRejectedAndNotStored() throws Exception {
        // 형식 경계의 세부 조합은 MemoryInsightServiceValidateTest가 검증한다.
        when(interpreter.interpret(any())).thenReturn(new AiContracts.AiResult<>(new MemoryInsightContracts.Insight(null, "", null, null), 1, 1));
        generate(hash()).andExpect(status().isUnprocessableEntity());
        assertThat(insights()).isZero();
        mvc.perform(get(url()).with(owner)).andExpect(jsonPath("$.saved").value(org.hamcrest.Matchers.nullValue()));
    }
    @Test void providerFailureLeavesOriginalUsable() throws Exception {
        when(interpreter.interpret(any())).thenThrow(new IllegalStateException("fixture failure"));
        generate(hash()).andExpect(status().isUnprocessableEntity());
        assertThat(insights()).isZero();
        mvc.perform(get("/api/v1/decisions/{id}/memories", current).with(owner)).andExpect(status().isOk()).andExpect(jsonPath("$[0].rationale").value("사용하던 휴대폰과 연동"));
    }
    @Test void currentInputChangesDuringCallRejectResult() throws Exception {
        var hash = hash();
        when(interpreter.interpret(any())).thenAnswer(call -> { jdbc.update("update decisions set title='다른 용도' where id=?", current); return result(); });
        generate(hash).andExpect(status().isConflict());
        assertThat(jdbc.queryForObject("select count(*) from memory_insights where decision_id=?", Integer.class, current)).isZero();
    }
    @Test void trashedOrCorrectingSourceCannotBeUsed() throws Exception {
        var hash = hash();
        jdbc.update("update decisions set edit_mode='CORRECTION' where id=?", source);
        generate(hash).andExpect(status().isNotFound());
        jdbc.update("update decisions set edit_mode=null, deleted_at=now() where id=?", source);
        mvc.perform(get(url()).with(owner)).andExpect(status().isNotFound());
        verifyNoInteractions(interpreter);
    }
}
