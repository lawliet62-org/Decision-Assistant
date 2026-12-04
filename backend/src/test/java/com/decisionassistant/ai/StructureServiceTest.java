package com.decisionassistant.ai;

import com.decisionassistant.common.ConflictException;
import com.decisionassistant.common.InvalidDecisionException;
import com.decisionassistant.common.NotFoundException;
import com.decisionassistant.decision.Decision;
import com.decisionassistant.decision.DecisionDtos;
import com.decisionassistant.decision.DecisionService;
import com.decisionassistant.decision.DecisionTaskWriter;
import com.decisionassistant.decision.DecisionTypes;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.ObjectProvider;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;

import static com.decisionassistant.ai.AiContracts.*;
import static com.decisionassistant.ai.AiDtos.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class StructureServiceTest {

    private static final UUID DECISION_ID = UUID.randomUUID();
    private static final UUID OPTION_ID = UUID.randomUUID();

    private final DecisionService decisions = mock(DecisionService.class);
    private final StructureRunRepository runs = mock(StructureRunRepository.class);
    private final DecisionTaskWriter writer = mock(DecisionTaskWriter.class);
    private final DecisionStructurer structurer = mock(DecisionStructurer.class);
    private final Decision parent = mock(Decision.class);
    private final List<StructureRun.Status> savedStatuses = new ArrayList<>();
    private final List<StructureRun> savedRuns = new ArrayList<>();

    @BeforeEach
    void setUp() {
        when(decisions.get(DECISION_ID)).thenReturn(decision(3));
        when(parent.version()).thenReturn(3L);
        when(writer.write(eq(DECISION_ID), any())).thenAnswer(call -> {
            Function<Decision, ?> action = call.getArgument(1);
            return action.apply(parent);
        });
        when(runs.saveAndFlush(any())).thenAnswer(call -> {
            StructureRun run = call.getArgument(0);
            savedStatuses.add(run.status());
            savedRuns.add(run);
            return run;
        });
    }

    private StructureService service(boolean enabled, String provider, DecisionStructurer adapter) {
        var properties = new AiProperties(enabled, provider, "fixture-model", Duration.ofSeconds(5));
        @SuppressWarnings("unchecked")
        ObjectProvider<DecisionStructurer> structurers = mock(ObjectProvider.class);
        when(structurers.getIfAvailable()).thenReturn(adapter);
        return new StructureService(decisions, runs, structurers, new AiCallExecutor(properties), properties,
                new AiDataPolicy(properties), writer);
    }

    private static DecisionDtos.DecisionResponse decision(long version) {
        var criteria = List.of(
                new DecisionDtos.CriterionData(UUID.randomUUID(), "가격", DecisionTypes.CriterionKind.NUMERIC_UTILITY,
                        DecisionTypes.PreferenceDirection.LOWER_BETTER, new BigDecimal("7"), new BigDecimal("900000"),
                        new BigDecimal("300000"), "KRW", true),
                new DecisionDtos.CriterionData(UUID.randomUUID(), "비활성 기준", DecisionTypes.CriterionKind.RATING_1_TO_5,
                        DecisionTypes.PreferenceDirection.HIGHER_BETTER, BigDecimal.ONE, null, null, null, false));
        var options = List.of(new DecisionDtos.OptionData(OPTION_ID, "후보 A", "설명 A",
                "https://example.com/a", "붙여 넣은 사양"));
        return new DecisionDtos.DecisionResponse(DECISION_ID, version, "노트북 비교", DecisionTypes.TemplateKey.CUSTOM,
                "fixture", DecisionTypes.DecisionStatus.DRAFT,
                new DecisionDtos.ContextData("출장용", new BigDecimal("1500000"), "KRW", "가벼운 제품 선호"),
                options, criteria, List.of(), List.of(), List.of(), List.of(), List.of(), null,
                Instant.EPOCH, Instant.EPOCH, null, List.of(), null, null, null, null, null, null, true);
    }

    private static CreateStructureProposalRequest request(long version, Boolean acknowledged) {
        return new CreateStructureProposalRequest(version, true, acknowledged);
    }

    private static StructureProposal proposal() {
        return new StructureProposal(List.of(), List.of(new ValueSuggestion(OPTION_ID.toString(), "가격",
                new BigDecimal("1200000"), null, "ESTIMATED", "사양표")), List.of(), List.of("무게"), List.of());
    }

    @ParameterizedTest
    @CsvSource(value = {"false", "null"}, nullValues = "null")
    void geminiWithoutSensitiveDataAcknowledgementIsRejectedBeforeAnyRecordOrProviderCall(Boolean acknowledged) {
        var service = service(true, "gemini", structurer);

        assertThatThrownBy(() -> service.create(DECISION_ID, request(3, acknowledged)))
                .isInstanceOfSatisfying(InvalidDecisionException.class,
                        exception -> assertThat(exception.violations()).anyMatch(item -> item.contains("Gemini API")));
        verifyNoInteractions(decisions, runs, writer, structurer);
    }

    @Test
    void openAiDoesNotRequireSensitiveDataAcknowledgement() {
        when(structurer.structure(any())).thenReturn(new AiResult<>(proposal(), 10, 20));

        var response = service(true, "openai", structurer).create(DECISION_ID, request(3, null));

        assertThat(response.status()).isEqualTo(StructureRun.Status.SUCCEEDED);
        verify(structurer).structure(any());
    }

    @Test
    void staleExpectedVersionIsRejectedBeforeAnyRecordOrProviderCall() {
        var service = service(true, "gemini", structurer);

        assertThatThrownBy(() -> service.create(DECISION_ID, request(2, true))).isInstanceOf(ConflictException.class);
        verifyNoInteractions(runs, writer, structurer);
    }

    @Test
    void versionChangedBeforeTheParentLockIsRejectedWithoutRecordOrProviderCall() {
        when(parent.version()).thenReturn(4L);
        var service = service(true, "gemini", structurer);

        assertThatThrownBy(() -> service.create(DECISION_ID, request(3, true))).isInstanceOf(ConflictException.class);
        verifyNoInteractions(runs, structurer);
    }

    @Test
    void missingOrTrashedParentAtLockTimeStopsBeforeProviderCall() {
        when(writer.write(eq(DECISION_ID), any())).thenThrow(new NotFoundException("결정을 찾을 수 없습니다."));
        var service = service(true, "gemini", structurer);

        assertThatThrownBy(() -> service.create(DECISION_ID, request(3, true))).isInstanceOf(NotFoundException.class);
        verifyNoInteractions(runs, structurer);
    }

    @ParameterizedTest
    @CsvSource({"false,true", "true,false", "false,false"})
    void disabledAiOrMissingAdapterRecordsFailureWithoutProviderCall(boolean enabled, boolean adapterPresent) {
        var service = service(enabled, "gemini", adapterPresent ? structurer : null);

        var response = service.create(DECISION_ID, request(3, true));

        assertThat(savedStatuses).containsExactly(StructureRun.Status.PENDING, StructureRun.Status.FAILED);
        assertThat(response.status()).isEqualTo(StructureRun.Status.FAILED);
        assertThat(response.error()).contains("비활성화");
        assertThat(response.proposal()).isNull();
        assertThat(response.latencyMs()).isZero();
        assertThat(response.inputTokens()).isNull();
        assertThat(response.outputTokens()).isNull();
        assertThat(response.provider()).isEqualTo("gemini");
        assertThat(response.model()).isEqualTo("fixture-model");
        verifyNoInteractions(structurer);
    }

    @Test
    void successStoresProposalWithProviderPromptSchemaAndTokenMetadata() {
        var proposal = proposal();
        when(structurer.structure(any())).thenReturn(new AiResult<>(proposal, 120, 45));

        var response = service(true, "gemini", structurer).create(DECISION_ID, request(3, true));

        assertThat(savedStatuses).containsExactly(StructureRun.Status.PENDING, StructureRun.Status.SUCCEEDED);
        assertThat(savedRuns).hasSize(2).allSatisfy(run -> assertThat(run).isSameAs(savedRuns.getFirst()));
        assertThat(response.id()).isEqualTo(savedRuns.getFirst().id());
        assertThat(response.decisionId()).isEqualTo(DECISION_ID);
        assertThat(response.decisionVersion()).isEqualTo(3);
        assertThat(response.status()).isEqualTo(StructureRun.Status.SUCCEEDED);
        assertThat(response.proposal()).isEqualTo(proposal);
        assertThat(response.error()).isNull();
        assertThat(response.provider()).isEqualTo("gemini");
        assertThat(response.model()).isEqualTo("fixture-model");
        assertThat(response.promptVersion()).isEqualTo(StructureService.PROMPT_VERSION);
        assertThat(response.schemaVersion()).isEqualTo(StructureService.SCHEMA_VERSION);
        assertThat(response.inputTokens()).isEqualTo(120);
        assertThat(response.outputTokens()).isEqualTo(45);
        assertThat(response.latencyMs()).isNotNull().isNotNegative();
        assertThat(response.createdAt()).isNotNull();
    }

    @Test
    void providerFailureIsRecordedWithoutProposalOrTokensAndDoesNotTouchTheDecision() {
        when(structurer.structure(any())).thenThrow(new IllegalStateException("quota exceeded"));

        var response = service(true, "gemini", structurer).create(DECISION_ID, request(3, true));

        assertThat(savedStatuses).containsExactly(StructureRun.Status.PENDING, StructureRun.Status.FAILED);
        assertThat(response.status()).isEqualTo(StructureRun.Status.FAILED);
        // 오류 문구에 provider 원문을 담을지는 문서가 정하지 않았다. 실패 사유가 기록된다는 것만 확인한다.
        assertThat(response.error()).isNotBlank();
        assertThat(response.proposal()).isNull();
        assertThat(response.inputTokens()).isNull();
        assertThat(response.outputTokens()).isNull();
        assertThat(response.promptVersion()).isEqualTo(StructureService.PROMPT_VERSION);
        assertThat(response.schemaVersion()).isEqualTo(StructureService.SCHEMA_VERSION);
        verify(structurer, times(1)).structure(any());
        // 실패해도 Decision을 조회만 하고 변경 API를 호출하지 않는다.
        verify(decisions).get(DECISION_ID);
        verifyNoMoreInteractions(decisions);
        verify(parent, atLeastOnce()).version();
        verifyNoMoreInteractions(parent);
    }

    @Test
    void sendsOnlyActiveCriteriaAndTheSameSnapshotThatIsStored() {
        var sent = new ArrayList<StructureInput>();
        when(structurer.structure(any())).thenAnswer(call -> {
            sent.add(call.getArgument(0));
            return new AiResult<>(proposal(), 1, 1);
        });

        service(true, "gemini", structurer).create(DECISION_ID, request(3, true));

        assertThat(sent).singleElement().isEqualTo(new StructureInput("노트북 비교", "출장용", "가벼운 제품 선호",
                List.of(new OptionInput(OPTION_ID, "후보 A", "설명 A", "붙여 넣은 사양")),
                List.of(new CriterionInput("가격", DecisionTypes.CriterionKind.NUMERIC_UTILITY, "KRW"))));
        assertThat(savedRuns.getFirst().inputSnapshot()).isSameAs(sent.getFirst());
        assertThat(savedRuns.getFirst().decisionVersion()).isEqualTo(3);
    }

    @Test
    void serializedProviderInputCarriesCriterionNameKindUnitOnlyAndNoDecisionIdentity() {
        var sent = new ArrayList<StructureInput>();
        when(structurer.structure(any())).thenAnswer(call -> {
            sent.add(call.getArgument(0));
            return new AiResult<>(proposal(), 1, 1);
        });
        service(true, "gemini", structurer).create(DECISION_ID, request(3, true));
        var mapper = new ObjectMapper();

        var json = mapper.readTree(mapper.writeValueAsString(sent.getFirst()));

        assertThat(json.toString()).doesNotContain(DECISION_ID.toString()).doesNotContain("비활성 기준");
        assertThat(json.get("criteria")).singleElement().satisfies(criterion -> {
            assertThat(criterion.propertyNames()).containsExactlyInAnyOrder("name", "kind", "unit");
            assertThat(criterion.get("name").asString()).isEqualTo("가격");
        });
        assertThat(json.get("options").get(0).get("sourceText").asString()).isEqualTo("붙여 넣은 사양");
    }

    @ParameterizedTest
    @CsvSource({
            "true,true,gemini,true,true",
            "true,false,gemini,false,true",
            "false,true,gemini,false,true",
            "true,true,openai,true,false"
    })
    void capabilitiesReportEnabledOnlyWithAdapterAndProviderSpecificAcknowledgement(
            boolean enabled, boolean adapterPresent, String provider, boolean expectedEnabled, boolean expectedAck) {
        var capabilities = service(enabled, provider, adapterPresent ? structurer : null).capabilities();

        assertThat(capabilities.enabled()).isEqualTo(expectedEnabled);
        assertThat(capabilities.provider()).isEqualTo(provider);
        assertThat(capabilities.model()).isEqualTo("fixture-model");
        assertThat(capabilities.requiresSensitiveDataAcknowledgement()).isEqualTo(expectedAck);
        assertThat(capabilities.dataNotice()).isNotBlank();
        verifyNoInteractions(structurer);
    }
}
